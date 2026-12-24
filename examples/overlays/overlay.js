// kubejs/client_scripts/director/overlay.js
// /director reload     /director preview overlay_demo
Director.overlay('overlay_demo', 1, JSON.stringify({
  start: 0.2, duration: 4.4, fadeIn: 0.25, fadeOut: 0.4,
  at: [1480, 120], canvas: [300, 44], width: 600, perspective: 1300,
  motion: [
    { t: 0, scale: 0.7, rotation: [36, 0, -6] },
    { t: 0.65, scale: 1, rotation: [0, 0, 0] }
  ],
  draw: [
    { type: 'rect', from: [0, 0], to: [300, 44], color: '#E0102033', fill: true },
    { type: 'text', at: [150, 14], size: 17, align: 'center',
      text: 'KubeJS  /  第二个关键帧', color: '#56F7D3', reveal: 0.8 }
  ]
}))

// Replace this factory with a client-only Screen from your mod.
Director.registerGui('gear', () => {
  const Inventory = Java.loadClass('net.minecraft.client.gui.screens.inventory.InventoryScreen')
  return new Inventory(Client.player)
})
