package director.replay;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** Independent compressed tick records and authenticated local recordings. No Java object deserialization. */
final class Tape {
    static final int MAX_FRAME=48 << 20, MAX_TICKS=36_000, PERIOD=200;
    private static final long DISK_LIMIT=2L<<30;
    private static final int VERSION=0x44525031;
    private static final int SIGNATURE=32;
    record Frame(int tick,boolean snapshot,byte[] bytes) {}
    static final class QueueFull extends IOException {
        QueueFull() { super("回放压缩速度不足，已保留已录片段"); }
    }
    private record Index(long offset,int raw,int compressed,boolean snapshot) {}

    private static byte[] random(int size) {
        byte[] b=new byte[size]; new SecureRandom().nextBytes(b); return b;
    }
    private static byte[] secret(Path directory,boolean create) throws IOException {
        Path file=directory.resolve(".local-key");
        if(create && Files.notExists(file)) Files.write(file,random(32),StandardOpenOption.CREATE_NEW);
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)!=32)
            throw new IOException("本机回放密钥丢失");
        return Files.readAllBytes(file);
    }
    private static Mac signer(byte[] key,byte[] nonce) throws IOException {
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key,"HmacSHA256"));
            mac.update(nonce);return mac;
        }catch(GeneralSecurityException ex){throw new IOException(ex);}
    }
    private static byte[] signature(byte[] key,byte[] nonce,int tick,boolean full,int size,byte[] encoded) throws IOException {
        Mac mac=signer(key,nonce);
        mac.update(java.nio.ByteBuffer.allocate(9).putInt(tick).put((byte)(full?1:0)).putInt(size).array());
        return mac.doFinal(encoded);
    }
    static class Writer implements AutoCloseable {
        private final Path destination,temporary;
        private final byte[] key,nonce=random(16);
        private final DataOutputStream output;
        private final ArrayBlockingQueue<Frame> queue=new ArrayBlockingQueue<>(24);
        private final Semaphore bytes=new Semaphore(64<<20);
        private final Thread worker;
        private volatile IOException failure;
        private int next;
        private volatile boolean closed;
        private static final Frame END=new Frame(-1,false,null);
        Writer(Path file) throws IOException {
            destination=file;
            if(Files.exists(file))throw new IOException("回放已存在，请换一个名称");
            Files.createDirectories(file.getParent());
            if(Files.getFileStore(file.getParent()).getUsableSpace()<512L<<20)
                throw new IOException("可用空间不足");
            key=secret(file.getParent(),true);
            temporary=Files.createTempFile(file.getParent(),".recording-",".partial");
            output=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary),128<<10));
            worker=new Thread(this::loop,"Director replay compressor");worker.setDaemon(true);worker.start();
        }
        int next(){return next;}
        void submit(byte[] data,boolean snapshot)throws IOException {
            if(failure!=null) throw failure;
            if(closed||next>=MAX_TICKS||data.length>MAX_FRAME||data.length==0||(next%PERIOD==0&&!snapshot))
                throw new IOException("回放达到上限，录制停止");
            if(!bytes.tryAcquire(data.length))throw new IOException("回放缓存已满");
            if(!queue.offer(new Frame(next,snapshot,data))){
                bytes.release(data.length);throw new QueueFull();
            }
            next++;
        }
        private void loop() {
            long total=20;
            Deflater compressor=new Deflater(Deflater.BEST_SPEED);
            try(output) {
                output.writeInt(VERSION);output.write(nonce);
                int count=0;
                while(true) {
                    Frame frame=queue.take();
                    if(frame==END)break;
                    compressor.reset();
                    ByteArrayOutputStream memory=new ByteArrayOutputStream();
                    try(var stream=new DeflaterOutputStream(memory,compressor,32768)){stream.write(frame.bytes);}
                    byte[] compressed=memory.toByteArray();
                    total+=compressed.length+SIGNATURE+9;
                    if(total>DISK_LIMIT || (count%100==0 && Files.getFileStore(temporary).getUsableSpace()<256L<<20))
                        throw new IOException("回放空间不足");
                    output.writeBoolean(frame.snapshot);
                    output.writeInt(frame.bytes.length);output.writeInt(compressed.length);
                    output.write(compressed);
                    output.write(signature(key,nonce,count++,frame.snapshot,frame.bytes.length,compressed));
                    bytes.release(frame.bytes.length);
                }
                output.writeBoolean(false);output.writeInt(0);output.writeInt(count);
                output.write(signature(key,nonce,count,false,0,new byte[0]));
            } catch(Exception e){failure=new IOException("回放写入失败",e);}
            finally{compressor.end();queue.clear();}
        }
        public void close() throws IOException {
            if(closed)return;
            closed=true;
            try {
                if(failure==null&&!queue.offer(END,3,TimeUnit.SECONDS))throw new IOException("回放写入超时");
                worker.join(8000);
                if(worker.isAlive())throw new IOException("回放写入超时");
                if(failure!=null)throw failure;
                if(next==0){Files.deleteIfExists(temporary);return;}
                Files.move(temporary,destination);
            }catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IOException(ex);}
            finally{if(worker.isAlive())worker.interrupt();}
        }
    }

    static final class Reader implements AutoCloseable {
        private final RandomAccessFile file;
        private final byte[] key,nonce=new byte[16];
        private final List<Index> index=new ArrayList<>();
        Reader(Path path)throws IOException{
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>DISK_LIMIT+64)throw bad();
            key=secret(path.getParent(),false);
            file=new RandomAccessFile(path.toFile(),"r");
            try {
                if(file.readInt()!=VERSION)throw bad();
                file.readFully(nonce);
                // A single read per header. RandomAccessFile.readInt would issue
                // four single-byte reads for each field while walking a long take.
                byte[] header=new byte[9];
                var fields=java.nio.ByteBuffer.wrap(header);
                while(true){
                    file.readFully(header);
                    if(header[0]!=0&&header[0]!=1)throw bad();
                    boolean full=header[0]!=0;
                    int size=fields.getInt(1),length=fields.getInt(5);
                    if(size==0){
                        if(index.isEmpty()||length!=index.size()||full)throw bad();
                        authenticate(length,false,0,new byte[0]);
                        if(file.getFilePointer()!=file.length())throw bad();
                        break;
                    }
                    if(index.size()>=MAX_TICKS||index.size()%PERIOD==0&&!full||size<0||size>MAX_FRAME
                            ||length<1||length>MAX_FRAME+(1<<20))throw bad();
                    long start=file.getFilePointer();
                    index.add(new Index(start,size,length,full));
                    file.seek(start+length+SIGNATURE);
                }
            }catch(IOException|RuntimeException e){file.close();throw e;}
        }
        private void authenticate(int tick,boolean full,int raw,byte[] bytes)throws IOException {
            byte[] sig=new byte[SIGNATURE];file.readFully(sig);
            if(!MessageDigest.isEqual(sig,signature(key,nonce,tick,full,raw,bytes)))throw bad();
        }
        private static IOException bad(){return new IOException("回放格式无效或签名不属于本机");}
        int count(){return index.size();}
        int base(int tick){while(tick>0&&!index.get(tick).snapshot)tick--;return tick;}
        Frame read(int tick)throws IOException {
            Index i=index.get(tick);
            byte[] data=new byte[i.compressed];file.seek(i.offset);file.readFully(data);
            authenticate(tick,i.snapshot,i.raw,data);
            try(var input=new InflaterInputStream(new ByteArrayInputStream(data))){
                byte[] raw=new byte[i.raw];new DataInputStream(input).readFully(raw);
                if(input.read()!=-1)throw bad();
                return new Frame(tick,i.snapshot,raw);
            }
        }
        public void close()throws IOException{file.close();}
    }
}
