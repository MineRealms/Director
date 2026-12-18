package director.replay;

import java.io.*;
import java.security.*;
import java.util.HexFormat;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.*;
import net.minecraft.world.level.block.Block;

/** Palette and synchronized-data codecs contain numerical registry ids. Reject an incompatible host before decoding them. */
final class RegistryIdentity {
    private RegistryIdentity(){}
    static String of(ClientLevel level)throws IOException{
        MessageDigest digest;
        try {digest=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IOException(e);}
        try(var out=new DataOutputStream(new BufferedOutputStream(
                new DigestOutputStream(OutputStream.nullOutputStream(),digest)))){
            out.writeUTF(Protocol.FORMAT);
            out.writeUTF(level.dimension().location().toString());
            out.writeInt(level.getMinBuildHeight());out.writeInt(level.getHeight());
            out.writeBoolean(level.dimensionType().hasSkyLight());
            for(String mod:Protocol.mods())out.writeUTF(mod);
            registry(out,BuiltInRegistries.BLOCK);
            registry(out,BuiltInRegistries.BLOCK_ENTITY_TYPE);
            registry(out,BuiltInRegistries.ENTITY_TYPE);
            registry(out,BuiltInRegistries.ITEM);
            registry(out,BuiltInRegistries.FLUID);
            registry(out,level.registryAccess().registryOrThrow(Registries.BIOME));
            // Registry ID order alone does not specify the state palette.
            for(Block b:BuiltInRegistries.BLOCK) {
                var states=b.getStateDefinition().getPossibleStates();
                out.writeInt(states.size());
                out.writeInt(Block.getId(states.get(0)));
                out.writeInt(Block.getId(states.get(states.size()-1)));
            }
        }
        return Protocol.FORMAT+"/"+HexFormat.of().formatHex(digest.digest());
    }
    private static <T> void registry(DataOutputStream out,Registry<T> registry)throws IOException{
        out.writeInt(registry.size());
        for(T value:registry){
            out.writeInt(registry.getId(value));out.writeUTF(registry.getKey(value).toString());
        }
    }
}
