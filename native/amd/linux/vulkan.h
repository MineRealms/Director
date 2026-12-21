// Shared image is exclusive: every GL access is bracketed by an external
// queue-family release/acquire and two exported binary semaphores.
#pragma once
#include "interop.h"
#include <algorithm>

namespace {
struct Vulkan {
    Library lib{"libvulkan.so.1"};
#define VK_FN(name) PFN_vk##name name = lib.load<PFN_vk##name>("vk" #name)
    VK_FN(CreateInstance);
    VK_FN(DestroyInstance);
    VK_FN(EnumeratePhysicalDevices);
    VK_FN(GetPhysicalDeviceProperties2);
    VK_FN(GetPhysicalDeviceFeatures2);
    VK_FN(GetPhysicalDeviceMemoryProperties);
    VK_FN(GetPhysicalDeviceQueueFamilyProperties);
    VK_FN(EnumerateDeviceExtensionProperties);
    VK_FN(GetPhysicalDeviceImageFormatProperties2);
    VK_FN(CreateDevice);
    VK_FN(DestroyDevice);
    VK_FN(GetDeviceProcAddr);
    VK_FN(GetDeviceQueue);
    VK_FN(CreateImage);
    VK_FN(DestroyImage);
    VK_FN(GetImageMemoryRequirements);
    VK_FN(AllocateMemory);
    VK_FN(FreeMemory);
    VK_FN(BindImageMemory);
    VK_FN(CreateSemaphore);
    VK_FN(DestroySemaphore);
    VK_FN(CreateCommandPool);
    VK_FN(DestroyCommandPool);
    VK_FN(AllocateCommandBuffers);
    VK_FN(ResetCommandBuffer);
    VK_FN(BeginCommandBuffer);
    VK_FN(EndCommandBuffer);
    VK_FN(CmdPipelineBarrier);
    VK_FN(CmdCopyImage);
    VK_FN(QueueSubmit);
    VK_FN(CreateFence);
    VK_FN(DestroyFence);
    VK_FN(WaitForFences);
    VK_FN(ResetFences);
    VK_FN(DeviceWaitIdle);
#undef VK_FN
    amf::AMFVulkanDevice native{sizeof(amf::AMFVulkanDevice)};
    VkInstance& instance = native.hInstance;
    VkPhysicalDevice& physical = native.hPhysicalDevice;
    VkDevice& device = native.hDevice;
    uint32_t family = UINT32_MAX;
    VkQueue queue{};
    VkCommandPool pool{};
    VkCommandBuffer cmd{};
    VkFence fence{};
    VkImage image{};
    VkDeviceMemory memory{};
    VkSemaphore ready{}, rendered{};
    VkExtent3D extent{};
    static constexpr uint64_t timeout = 15'000'000'000ULL;

    void init(GL& gl, amf::AMFContext1* context, uint32_t width, uint32_t height) {
        extent = {width, height, 1};
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.pApplicationName = "Director";
        app.apiVersion = VK_API_VERSION_1_3;
        VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        ci.pApplicationInfo = &app;
        const char* surfaceExt = VK_KHR_SURFACE_EXTENSION_NAME; // AMF may request swapchain.
        ci.ppEnabledExtensionNames = &surfaceExt;
        ci.enabledExtensionCount = 1;
        check(CreateInstance(&ci, nullptr, &instance), "Vulkan 1.3 instance");
        uint32_t count = 0;
        check(EnumeratePhysicalDevices(instance, &count, nullptr), "Vulkan GPU count");
        std::vector<VkPhysicalDevice> devices(count);
        check(EnumeratePhysicalDevices(instance, &count, devices.data()), "Vulkan GPUs");
        for (auto gpu : devices) {
            VkPhysicalDeviceIDProperties id{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ID_PROPERTIES};
            VkPhysicalDeviceProperties2 info{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &id};
            GetPhysicalDeviceProperties2(gpu, &info);
            if (info.properties.vendorID == 0x1002 && info.properties.apiVersion >= VK_API_VERSION_1_3
                && !memcmp(gl.deviceUUID, id.deviceUUID, VK_UUID_SIZE)
                && !memcmp(gl.driverUUID, id.driverUUID, VK_UUID_SIZE)) {
                physical = gpu;
                break;
            }
        }
        require(physical, "No Vulkan 1.3 AMD GPU matching GL device and driver UUIDs");
        createDevice(context);
        createTexture(gl);
        createSemaphore(gl, ready, gl.ready);
        createSemaphore(gl, rendered, gl.rendered);
        VkCommandPoolCreateInfo pc{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        pc.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        pc.queueFamilyIndex = family;
        check(CreateCommandPool(device, &pc, nullptr, &pool), "vkCreateCommandPool");
        VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        ai.commandPool = pool;
        ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        ai.commandBufferCount = 1;
        check(AllocateCommandBuffers(device, &ai, &cmd), "vkAllocateCommandBuffers");
        VkFenceCreateInfo fc{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        check(CreateFence(device, &fc, nullptr, &fence), "vkCreateFence");
        transfer(nullptr); // Layout and signal for the very first begin().
    }

    void createDevice(amf::AMFContext1* context) {
        uint32_t count = 0;
        GetPhysicalDeviceQueueFamilyProperties(physical, &count, nullptr);
        std::vector<VkQueueFamilyProperties> families(count);
        GetPhysicalDeviceQueueFamilyProperties(physical, &count, families.data());
        std::vector<VkDeviceQueueCreateInfo> queues;
        const float priority = 1;
        for (uint32_t i = 0; i < count; ++i) {
            auto flags = families[i].queueFlags;
            if (!(flags & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT |
                           VK_QUEUE_VIDEO_DECODE_BIT_KHR | VK_QUEUE_VIDEO_ENCODE_BIT_KHR))) continue;
            if (family == UINT32_MAX && (flags & VK_QUEUE_GRAPHICS_BIT)) family = i;
            VkDeviceQueueCreateInfo qc{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
            qc.queueFamilyIndex = i;
            qc.queueCount = 1;
            qc.pQueuePriorities = &priority;
            queues.push_back(qc);
        }
        require(family != UINT32_MAX, "Vulkan graphics queue");
        check(EnumerateDeviceExtensionProperties(physical, nullptr, &count, nullptr), "Vulkan extension count");
        std::vector<VkExtensionProperties> available(count);
        check(EnumerateDeviceExtensionProperties(physical, nullptr, &count, available.data()), "Vulkan extensions");
        auto supports = [&](const char* name) {
            return std::any_of(available.begin(), available.end(), [&](auto& ext) {
                return !strcmp(ext.extensionName, name);
            });
        };
        std::vector<const char*> extensions;
        for (auto name : {VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME, VK_KHR_EXTERNAL_SEMAPHORE_FD_EXTENSION_NAME}) {
            require(supports(name), name);
            extensions.push_back(name);
        }
        // AMF lists optional extensions as well as mandatory ones. Follow DeviceVulkan.cpp.
        amf_size n = 0;
        check(context->GetVulkanDeviceExtensions(&n, nullptr), "AMF extension count");
        std::vector<const char*> requested(n);
        if (n) check(context->GetVulkanDeviceExtensions(&n, requested.data()), "AMF extensions");
        requested.push_back(VK_AMD_DEVICE_COHERENT_MEMORY_EXTENSION_NAME);
        for (auto name : requested) {
            if (name && supports(name) && std::none_of(extensions.begin(), extensions.end(),
                [&](auto x) { return !strcmp(name, x); })) extensions.push_back(name);
        }
        VkPhysicalDeviceCoherentMemoryFeaturesAMD coherent{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_COHERENT_MEMORY_FEATURES_AMD};
        VkPhysicalDeviceShaderAtomicInt64Features atomics{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_ATOMIC_INT64_FEATURES};
        VkPhysicalDeviceDescriptorIndexingFeatures descriptors{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DESCRIPTOR_INDEXING_FEATURES, &atomics};
        VkPhysicalDeviceSynchronization2Features sync{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SYNCHRONIZATION_2_FEATURES, &descriptors};
        if (supports(VK_AMD_DEVICE_COHERENT_MEMORY_EXTENSION_NAME)) atomics.pNext = &coherent;
        VkPhysicalDeviceFeatures2 features{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &sync};
        GetPhysicalDeviceFeatures2(physical, &features);
        VkDeviceCreateInfo dc{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, &features};
        dc.queueCreateInfoCount = uint32_t(queues.size());
        dc.pQueueCreateInfos = queues.data();
        dc.enabledExtensionCount = uint32_t(extensions.size());
        dc.ppEnabledExtensionNames = extensions.data();
        check(CreateDevice(physical, &dc, nullptr, &device), "vkCreateDevice (AMF)");
        GetDeviceQueue(device, family, 0, &queue);
    }

    void createTexture(GL& gl) {
        constexpr auto opaque = VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_FD_BIT;
        constexpr auto usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
                               VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
        VkPhysicalDeviceExternalImageFormatInfo ex{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO};
        ex.handleType = opaque;
        VkPhysicalDeviceImageFormatInfo2 fmt{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2, &ex};
        fmt.format = VK_FORMAT_R8G8B8A8_UNORM;
        fmt.type = VK_IMAGE_TYPE_2D;
        fmt.tiling = VK_IMAGE_TILING_OPTIMAL;
        fmt.usage = usage;
        VkExternalImageFormatProperties ext{VK_STRUCTURE_TYPE_EXTERNAL_IMAGE_FORMAT_PROPERTIES};
        VkImageFormatProperties2 props{VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2, &ext};
        check(GetPhysicalDeviceImageFormatProperties2(physical, &fmt, &props), "External RGBA8 image format");
        require(ext.externalMemoryProperties.externalMemoryFeatures & VK_EXTERNAL_MEMORY_FEATURE_EXPORTABLE_BIT,
                "Vulkan RGBA8 image is not exportable");
        VkExternalMemoryImageCreateInfo external{VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO};
        external.handleTypes = opaque;
        VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, &external};
        ci.imageType = fmt.type;
        ci.format = fmt.format;
        ci.extent = extent;
        ci.mipLevels = ci.arrayLayers = 1;
        ci.samples = VK_SAMPLE_COUNT_1_BIT;
        ci.tiling = fmt.tiling;
        ci.usage = usage;
        ci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        check(CreateImage(device, &ci, nullptr, &image), "vkCreateImage");
        VkMemoryRequirements req{};
        GetImageMemoryRequirements(device, image, &req);
        VkPhysicalDeviceMemoryProperties mem{};
        GetPhysicalDeviceMemoryProperties(physical, &mem);
        VkMemoryDedicatedAllocateInfo dedicated{VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO};
        dedicated.image = image;
        VkExportMemoryAllocateInfo exp{VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO, &dedicated};
        exp.handleTypes = opaque;
        VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, &exp};
        ai.allocationSize = req.size;
        for (; ai.memoryTypeIndex < mem.memoryTypeCount; ++ai.memoryTypeIndex) {
            if ((req.memoryTypeBits & (1u << ai.memoryTypeIndex)) &&
                (mem.memoryTypes[ai.memoryTypeIndex].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)) break;
        }
        require(ai.memoryTypeIndex < mem.memoryTypeCount, "No exportable device-local memory");
        check(AllocateMemory(device, &ai, nullptr, &memory), "vkAllocateMemory");
        check(BindImageMemory(device, image, memory, 0), "vkBindImageMemory");
        auto getFd = reinterpret_cast<PFN_vkGetMemoryFdKHR>(GetDeviceProcAddr(device, "vkGetMemoryFdKHR"));
        require(getFd, "vkGetMemoryFdKHR");
        VkMemoryGetFdInfoKHR info{VK_STRUCTURE_TYPE_MEMORY_GET_FD_INFO_KHR};
        info.handleType = opaque;
        info.memory = memory;
        Fd fd;
        check(getFd(device, &info, &fd.value), "vkGetMemoryFdKHR");
        gl.importTexture(fd, req.size, extent.width, extent.height);
    }

    void createSemaphore(GL& gl, VkSemaphore& semaphore, unsigned& id) {
        VkExportSemaphoreCreateInfo exp{VK_STRUCTURE_TYPE_EXPORT_SEMAPHORE_CREATE_INFO};
        exp.handleTypes = VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_OPAQUE_FD_BIT;
        VkSemaphoreCreateInfo ci{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO, &exp};
        check(CreateSemaphore(device, &ci, nullptr, &semaphore), "Vulkan external semaphore");
        auto getFd = reinterpret_cast<PFN_vkGetSemaphoreFdKHR>(GetDeviceProcAddr(device, "vkGetSemaphoreFdKHR"));
        require(getFd, "vkGetSemaphoreFdKHR");
        VkSemaphoreGetFdInfoKHR info{VK_STRUCTURE_TYPE_SEMAPHORE_GET_FD_INFO_KHR};
        info.handleType = VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_OPAQUE_FD_BIT;
        info.semaphore = semaphore;
        Fd fd;
        check(getFd(device, &info, &fd.value), "vkGetSemaphoreFdKHR");
        gl.importSemaphore(fd, id);
    }

    void barrier(VkImage target, VkImageLayout oldLayout, VkImageLayout newLayout,
                 VkAccessFlags src, VkAccessFlags dst, uint32_t from = VK_QUEUE_FAMILY_IGNORED,
                 uint32_t to = VK_QUEUE_FAMILY_IGNORED) {
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.srcAccessMask = src;
        b.dstAccessMask = dst;
        b.oldLayout = oldLayout;
        b.newLayout = newLayout;
        b.srcQueueFamilyIndex = from;
        b.dstQueueFamilyIndex = to;
        b.image = target;
        b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                           0, 0, nullptr, 0, nullptr, 1, &b);
    }

    // Copy into AMF's own pool. Only the copy must finish before recycling our
    // command buffer; the converter and encoder may retain their input surfaces.
    void transfer(amf::AMFVulkanSurface* dst) {
        VkSemaphore waits[]{rendered, VK_NULL_HANDLE}, signals[]{ready, VK_NULL_HANDLE};
        VkPipelineStageFlags stages[]{VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT};
        VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        si.commandBufferCount = 1;
        si.pCommandBuffers = &cmd;
        si.pWaitSemaphores = waits;
        si.pWaitDstStageMask = stages;
        si.signalSemaphoreCount = 1;
        si.pSignalSemaphores = signals;
        check(ResetCommandBuffer(cmd, 0), "vkResetCommandBuffer");
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        check(BeginCommandBuffer(cmd, &begin), "vkBeginCommandBuffer");
        constexpr auto general = VK_IMAGE_LAYOUT_GENERAL;
        if (dst) {
            auto& sync = dst->Sync;
            require(!sync.pNext && sync.hSemaphore, "Expected AMF binary Vulkan semaphore");
            if (sync.hFence) {
                check(WaitForFences(device, 1, &sync.hFence, VK_TRUE, timeout), "AMF input fence");
                sync.hFence = nullptr; // AMF owns the fence.
            }
            si.waitSemaphoreCount = sync.bSubmitted ? 2 : 1;
            si.signalSemaphoreCount = 2;
            waits[1] = signals[1] = sync.hSemaphore;
            barrier(image, general, general, 0, VK_ACCESS_TRANSFER_READ_BIT, VK_QUEUE_FAMILY_EXTERNAL, family);
            barrier(dst->hImage, VkImageLayout(dst->eCurrentLayout), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    0, VK_ACCESS_TRANSFER_WRITE_BIT);
            VkImageCopy copy{};
            copy.srcSubresource = copy.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
            copy.extent = extent;
            CmdCopyImage(cmd, image, general, dst->hImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);
            barrier(dst->hImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, general,
                    VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_MEMORY_READ_BIT);
        }
        barrier(image, dst ? general : VK_IMAGE_LAYOUT_UNDEFINED, general,
                dst ? VK_ACCESS_TRANSFER_READ_BIT : 0, 0, family, VK_QUEUE_FAMILY_EXTERNAL);
        check(EndCommandBuffer(cmd), "vkEndCommandBuffer");
        check(ResetFences(device, 1, &fence), "vkResetFences");
        check(QueueSubmit(queue, 1, &si, fence), "vkQueueSubmit");
        if (dst) {
            dst->Sync.bSubmitted = true;
            dst->eCurrentLayout = general;
        }
        check(WaitForFences(device, 1, &fence, VK_TRUE, timeout), "Vulkan GL/AMF transfer");
    }

    ~Vulkan() {
        if (device) {
            DeviceWaitIdle(device);
            if (pool) DestroyCommandPool(device, pool, nullptr);
            if (fence) DestroyFence(device, fence, nullptr);
            if (ready) DestroySemaphore(device, ready, nullptr);
            if (rendered) DestroySemaphore(device, rendered, nullptr);
            if (image) DestroyImage(device, image, nullptr);
            if (memory) FreeMemory(device, memory, nullptr);
            DestroyDevice(device, nullptr);
        }
        if (instance) DestroyInstance(instance, nullptr);
    }
};
}
