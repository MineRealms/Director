package director.replay;

import com.mojang.authlib.GameProfile;
import director.actors.ActorPlayer;
import director.camera.CameraRig;
import director.camera.internal.CameraState;
import io.netty.buffer.*;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.*;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.chunk.DataLayer;

/** A read-only presentation of client-visible state. Packet.handle is deliberately never invoked. */
final class ReplayScene implements AutoCloseable {
    private final Minecraft mc=Minecraft.getInstance();
    final ClientLevel live=mc.level;
    private final Connection sink=Protocol.sink();
    private final String identity;
    private final net.minecraft.client.multiplayer.ClientPacketListener owner=mc.getConnection();
    private final net.minecraft.server.MinecraftServer host=mc.getSingleplayerServer();
    final String name;
    final Tape.Reader tape;
    private final Set<Long> chunks=new HashSet<>();
    private final Map<Integer,Entity> actors=new HashMap<>();
    private final Map<String,EntityType<?>> types=new HashMap<>();
    ClientLevel stage;
    private ReplayChunks tracker;
    private int cursor=-1;
    private double camX,camY,camZ;
    private float yaw,pitch;
    private double prevX,prevY,prevZ;
    private float prevYaw,prevPitch,renderFraction;
    private boolean automatic;
    private int depth;
    boolean paused;
    double speed=1,time;
    private double exportStart=Double.NaN;

    ReplayScene(Path file,String name)throws IOException {
        this.name=name;identity=RegistryIdentity.of(live);
        for(EntityType<?> type:BuiltInRegistries.ENTITY_TYPE)
            types.put(BuiltInRegistries.ENTITY_TYPE.getKey(type).toString(),type);
        tape=new Tape.Reader(file);
    }
    void tick()throws IOException{
        if(!paused&&Double.isNaN(exportStart)&&!mc.isPaused()&&mc.screen==null)seek(time+speed);
    }
    void sample(double seconds)throws IOException{
        if(Double.isNaN(exportStart))exportStart=time;
        seek(exportStart+seconds*20*speed);
    }
    void releaseClock(){exportStart=Double.NaN;}
    float renderPartial(float vanilla){
        double progress=ReplayEngine.partial();
        if(!paused&&Double.isNaN(exportStart))progress+=vanilla*speed;
        return renderFraction=(float)Math.max(0,Math.min(1,progress));
    }
    void seek(double tick)throws IOException {
        if(!ownsHost())throw new IOException("宿主世界已切换");
        if(!Double.isFinite(tick))throw new IOException("回放时间无效");
        time=Math.min(tape.count()-1,Math.max(0,tick));
        renderPartial(0);
        int goal=(int)time;
        if(goal==cursor)return;
        seeking=goal<cursor||cursor<0||goal-cursor>Tape.PERIOD;
        if(seeking)cursor=ReplayMotion.seekBase(tape,goal)-1;
        while(cursor<goal){
            var frame=tape.read(cursor+1);
            var data=Unpooled.wrappedBuffer(frame.bytes());
            try{apply(frame,data);}finally{data.release();}
            cursor++;seeking=false;
        }
        var light=stage.getLightEngine();
        if(light.hasLightWork())light.runLightUpdates();
        stage.updateSkyBrightness();
        if(cursor==tape.count()-1)paused=true;
    }

    private void bind(ClientLevel level) {
        var previous=mc.level;
        try{
            mc.level=level;
            mc.levelRenderer.setLevel(level);
            mc.particleEngine.setLevel(level);
            mc.getBlockEntityRenderDispatcher().setLevel(level);
        }finally{mc.level=previous;}
    }
    private void reset(int radius){
        if(stage!=null)discardStage();
        stage=new ClientLevel(Objects.requireNonNull(owner),
            new ClientLevel.ClientLevelData(live.getDifficulty(),false,false),live.dimension(),
            live.dimensionTypeRegistration(),radius+1,radius,mc::getProfiler,mc.levelRenderer,false,0L){
            @Override public void sendPacketToServer(Packet<?> packet) {}
            @Override public void disconnect() {}
        };
        bind(stage);
        tracker=ReplayChunks.attach(stage);
    }
    private void discardStage(){
        for(int id:actors.keySet())stage.removeEntity(id,Entity.RemovalReason.DISCARDED);
        for(long key:chunks)Protocol.drop(stage,new ChunkPos(key));
        chunks.clear();actors.clear();
        var old=stage;stage=null;tracker=null;
        Protocol.unload(old);
    }
    private void apply(Tape.Frame frame,ByteBuf data)throws IOException {
        FriendlyByteBuf in=Protocol.buffer(data,live);
        if(frame.snapshot()){
            if(!in.readUtf().equals(identity)||!in.readUtf().equals(live.dimension().location().toString()))
                throw new IOException("游戏版本、模组、注册表或维度与录制环境不匹配");
            int radius=in.readInt();
            if(radius<1||radius>8)throw new IOException("区块半径无效");
            // Natural checkpoint crossings update the same scene. Only rebuild on a random seek.
            if(stage==null||cursor+1!=frame.tick()||seeking)reset(radius);
        }
        int cx=in.readInt(),cz=in.readInt();
        stage.setGameTime(in.readLong());stage.setDayTime(in.readLong());
        stage.setRainLevel(in.readFloat());stage.setThunderLevel(in.readFloat());
        prevX=camX;prevY=camY;prevZ=camZ;prevYaw=yaw;prevPitch=pitch;
        camX=in.readDouble();camY=in.readDouble();camZ=in.readDouble();
        yaw=in.readFloat();pitch=in.readFloat();
        if(seeking||Math.abs(camX-prevX)+Math.abs(camY-prevY)+Math.abs(camZ-prevZ)>64){
            prevX=camX;prevY=camY;prevZ=camZ;prevYaw=yaw;prevPitch=pitch;
        }
        Set<Long> active=new HashSet<>();
        for(int n=in.readInt();n>0;n--)active.add(in.readLong());
        for(long key:chunks)if(!active.contains(key)){
            var pos=new ChunkPos(key);
            Protocol.drop(stage,pos);
            if(tracker!=null)tracker.update(pos.x,pos.z,false);
        }
        chunks.clear();chunks.addAll(active);
        stage.getChunkSource().updateViewCenter(cx,cz);
        for(int batch=0;batch<2;batch++)
            for(int n=in.readInt();n>0;n--)applyPacket(Protocol.read(data,stage));
        Set<Integer> seen=new HashSet<>();
        for(int n=in.readInt();n>0;n--){
            int id=in.readInt();
            boolean spawn=in.readBoolean();
            var prior=spawn && frame.snapshot() && !seeking ? motion(actors.get(id)) : null;
            boolean created=spawn && spawn(in,id);
            seen.add(id);
            int age=in.readInt();
            double x=in.readDouble(),y=in.readDouble(),z=in.readDouble();
            float ry=in.readFloat(),rx=in.readFloat(),head=in.readFloat(),body=in.readFloat();
            float vx=in.readFloat(),vy=in.readFloat(),vz=in.readFloat();
            Entity actor=actors.get(id);
            if(actor==null)continue;
            if(!spawn)actor.setOldPosAndRot();
            actor.tickCount=age;actor.setPos(x,y,z);actor.setYRot(ry);actor.setXRot(rx);
            actor.setDeltaMovement(vx,vy,vz);
            if(actor instanceof LivingEntity living){
                living.yHeadRotO=spawn?head:living.yHeadRot;
                living.yBodyRotO=spawn?body:living.yBodyRot;
                living.yHeadRot=head;living.yBodyRot=body;
            }
            if(actor instanceof ActorPlayer performer){
                ActorVisuals.read(in,stage,performer);
            }else if(spawn){
                if(prior!=null && prior.continues(actor.getId(),actor.getUUID(),actor.getType(),age)){
                    // Both renderers (xOld) and tracked cameras (xo) need the same endpoint.
                    actor.xOld=actor.xo=prior.x();
                    actor.yOld=actor.yo=prior.y();
                    actor.zOld=actor.zo=prior.z();
                    actor.yRotO=prior.yaw();actor.xRotO=prior.pitch();
                    if(actor instanceof LivingEntity living){
                        living.yHeadRotO=prior.head();living.yBodyRotO=prior.body();
                    }
                }else actor.setOldPosAndRot();
            }
            if(created)Protocol.add(stage,actor);
        }
        actors.keySet().removeIf(id->{
            if(seen.contains(id))return false;
            stage.removeEntity(id,Entity.RemovalReason.DISCARDED);return true;
        });
        if(in.isReadable())throw new IOException("回放数据尾部异常");
    }
    private boolean seeking;
    private static ReplayMotion<EntityType<?>> motion(Entity actor){
        if(actor==null||actor.isRemoved())return null;
        return new ReplayMotion<>(actor.getId(),actor.getUUID(),actor.getType(),actor.tickCount,
            actor.getX(),actor.getY(),actor.getZ(),actor.getYRot(),actor.getXRot(),
            actor.getYHeadRot(),actor instanceof LivingEntity living?living.yBodyRot:actor.getYRot());
    }
    /** Returns true only for entities that need to be attached to this stage. */
    private boolean spawn(FriendlyByteBuf in,int id)throws IOException{
        UUID uuid=in.readUUID();String type=in.readUtf();
        if(ActorVisuals.TYPE.equals(type)){
            String name=in.readUtf(16);
            if(id>=0 || !name.matches("[A-Za-z0-9_]{1,16}"))throw new IOException("演员身份无效");
            // Every checkpoint repeats the actor's full state, but crossing it naturally
            // should keep the existing skin, renderer and entity in the same scene.
            if(actors.get(id) instanceof ActorPlayer actor && !actor.isRemoved()
                    && actor.getUUID().equals(uuid) && actor.getGameProfile().getName().equals(name))return false;
            if(actors.remove(id)!=null)stage.removeEntity(id,Entity.RemovalReason.DISCARDED);
            var actor=new ActorPlayer(stage,uuid,name);
            actor.setId(id);
            actors.put(id,actor);
            return true;
        }
        if(actors.remove(id)!=null)stage.removeEntity(id,Entity.RemovalReason.DISCARDED);
        var kind=types.get(type);
        Entity entity;
        if(type.equals("minecraft:player")) {
            // The recording player is a remote copy on the stage. Vanilla first-person
            // culling checks the live camera entity, so it cannot hide that copy.
            entity=new RemotePlayer(stage,new GameProfile(uuid,in.readUtf())){
                @Override public boolean shouldRender(double x,double y,double z){
                    return !getBoundingBox().move(xOld-getX(),yOld-getY(),zOld-getZ())
                            .minmax(getBoundingBox()).inflate(.05).contains(x,y,z) && super.shouldRender(x,y,z);
                }
            };
        }else entity=kind==null?null:kind.create(stage);
        if(entity!=null){
            entity.setId(id);entity.setUUID(uuid);actors.put(id,entity);
        }
        if(in.readBoolean())applyPacket(Protocol.read(in,stage));
        if(in.readBoolean())applyPacket(Protocol.read(in,stage));
        return entity!=null;
    }
    private boolean present(int x,int z){return chunks.contains(ChunkPos.asLong(x,z));}
    private void applyPacket(Packet<?> packet){
        if(packet instanceof ClientboundLevelChunkWithLightPacket p) {
            int x=p.getX(),z=p.getZ();
            if(!present(x,z))return;
            var c=p.getChunkData();
            var buffer=c.getReadBuffer();
            try {
                var chunk=stage.getChunkSource().replaceWithPacketData(x,z,buffer,c.getHeightmaps(),c.getBlockEntitiesTagsConsumer(x,z));
                if(chunk==null)return;
                var sections=chunk.getSections();
                for(int i=0;i<sections.length;i++){
                    int y=stage.getSectionYFromSectionIndex(i);
                    stage.getLightEngine().updateSectionStatus(SectionPos.of(x,y,z),sections[i].hasOnlyAir());
                    stage.setSectionDirtyWithNeighbors(x,y,z);
                }
                light(x,z,p.getLightData());
            }finally{buffer.release();}
        } else if(packet instanceof ClientboundLightUpdatePacket p){
            if(present(p.getX(),p.getZ()))light(p.getX(),p.getZ(),p.getLightData());
        } else if(packet instanceof ClientboundBlockUpdatePacket p){
            set(p.getPos(),p.getBlockState());
        } else if(packet instanceof ClientboundSectionBlocksUpdatePacket p){
            p.runUpdates(this::set);
        } else if(packet instanceof ClientboundBlockEntityDataPacket p){
            if(present(p.getPos().getX()>>4,p.getPos().getZ()>>4))
                stage.getBlockEntity(p.getPos(),p.getType()).ifPresent(be->Protocol.update(be,p,stage,sink));
        } else if(packet instanceof ClientboundSetEntityDataPacket p){
            var entity=actors.get(p.id());
            if(entity!=null && !(entity instanceof ActorPlayer))entity.getEntityData().assignValues(p.packedItems());
        } else if(packet instanceof ClientboundSetEquipmentPacket p){
            if(actors.get(p.getEntity()) instanceof LivingEntity living && !(living instanceof ActorPlayer))
                p.getSlots().forEach(slot->living.setItemSlot(slot.getFirst(),slot.getSecond()));
        }
    }
    private void set(net.minecraft.core.BlockPos pos,net.minecraft.world.level.block.state.BlockState state){
        if(present(pos.getX()>>4,pos.getZ()>>4))stage.setBlock(pos,state,2|16);
    }
    private void light(int x,int z,ClientboundLightUpdatePacketData data){
        applyLayer(x,z,LightLayer.SKY,data.getSkyYMask(),data.getEmptySkyYMask(),data.getSkyUpdates());
        applyLayer(x,z,LightLayer.BLOCK,data.getBlockYMask(),data.getEmptyBlockYMask(),data.getBlockUpdates());
        stage.getLightEngine().setLightEnabled(new ChunkPos(x,z),true);
        if(tracker!=null)tracker.update(x,z,true);
    }
    private void applyLayer(int x,int z,LightLayer layer,BitSet values,BitSet empty,List<byte[]> updates){
        var engine=stage.getLightEngine();
        var iter=updates.iterator();
        for(int i=0;i<engine.getLightSectionCount();i++){
            if(!values.get(i)&&!empty.get(i))continue;
            int y=engine.getMinLightSection()+i;
            engine.queueSectionData(layer,SectionPos.of(x,y,z),values.get(i)?new DataLayer(iter.next()):new DataLayer());
            stage.setSectionDirtyWithNeighbors(x,y,z);
        }
    }
    boolean ownsHost(){
        return mc.getSingleplayerServer()==host && mc.getConnection()==owner && owner!=null
            && owner.getLevel()==live && (mc.level==live || depth>0&&mc.level==stage);
    }
    void before(){
        if(!ownsHost())return;
        if(depth++!=0)return;
        mc.level=stage;
        automatic=CameraState.active()==null;
        if(automatic){
            float t=renderFraction;
            CameraRig.set(prevX+t*(camX-prevX),prevY+t*(camY-prevY),prevZ+t*(camZ-prevZ),
                prevYaw+t*net.minecraft.util.Mth.wrapDegrees(yaw-prevYaw),
                prevPitch+t*(pitch-prevPitch),0,mc.options.fov().get());
        }
    }
    void after(){
        if(depth==0||--depth!=0)return;
        if(automatic)CameraRig.clear();
        if(mc.level==stage)mc.level=mc.getConnection()==owner ? owner.getLevel() : null;
    }
    public void close() throws IOException {
        while(depth>0)after();
        try {
            if(stage!=null)discardStage();
        }finally {
            try{if(ownsHost())bind(live);}finally{tape.close();}
        }
    }
}
