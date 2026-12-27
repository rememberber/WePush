package com.fangxuele.tool.push.maintenance;

import javax.crypto.*;
import javax.crypto.spec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;

/** Password-protected authenticated streaming container. One-MiB records are
 * independently authenticated, including sequence/length and an explicit EOF. */
final class ClassicBackupCrypto {
    private static final byte[] MAGIC={'W','P','B','K','P','1','0','\n'};
    private static final int CHUNK=1024*1024;
    private static final SecureRandom RANDOM=new SecureRandom();
    private ClassicBackupCrypto(){}
    private static byte[] key(char[] password,byte[] salt)throws Exception {
        PBEKeySpec spec=new PBEKeySpec(password,salt,310000,256);
        try{return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();}
        finally{spec.clearPassword();}
    }
    private static byte[] crypt(int mode,byte[] key,byte[] prefix,int index,int length,byte[] input)throws IOException{
        try{
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            byte[] nonce=ByteBuffer.allocate(12).put(prefix).putInt(index).array();
            c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
            c.updateAAD(ByteBuffer.allocate(MAGIC.length+8).put(MAGIC).putInt(index).putInt(length).array());
            return c.doFinal(input);
        }catch(Exception e){throw new IOException("备份密码不正确，或文件已损坏");}
    }
    static OutputStream encrypt(OutputStream raw,char[] password)throws IOException{
        try{
            DataOutputStream out=new DataOutputStream(raw);byte[] salt=new byte[16],prefix=new byte[8];RANDOM.nextBytes(salt);RANDOM.nextBytes(prefix);
            byte[] key=key(password,salt);out.write(MAGIC);out.write(salt);out.write(prefix);
            return new OutputStream(){
                private final byte[] buffer=new byte[CHUNK];private int used,index;private boolean closed;
                private void record(int length)throws IOException{if(index==Integer.MAX_VALUE)throw new IOException("备份超过记录上限");
                    out.writeInt(length);out.write(crypt(Cipher.ENCRYPT_MODE,key,prefix,index++,length,Arrays.copyOf(buffer,length)));used=0;}
                @Override public void write(int b)throws IOException{buffer[used++]=(byte)b;if(used==CHUNK)record(used);}
                @Override public void write(byte[] b,int off,int len)throws IOException{while(len>0){int n=Math.min(len,CHUNK-used);System.arraycopy(b,off,buffer,used,n);used+=n;off+=n;len-=n;if(used==CHUNK)record(used);}}
                @Override public void close()throws IOException{if(closed)return;closed=true;try{if(used>0)record(used);record(0);out.flush();}finally{Arrays.fill(key,(byte)0);Arrays.fill(buffer,(byte)0);out.close();}}
            };
        }catch(Exception e){throw new IOException("无法建立加密备份",e);}
    }
    static InputStream decrypt(InputStream raw,char[] password)throws IOException{
        try{
            DataInputStream in=new DataInputStream(raw);
            byte[] magic=in.readNBytes(MAGIC.length),salt=in.readNBytes(16),prefix=in.readNBytes(8);
            if(!Arrays.equals(magic,MAGIC)||salt.length!=16||prefix.length!=8)throw new IOException("不是有效的 Classic 加密备份");
            byte[] key=key(password,salt);
            return new InputStream(){
                private byte[] data=new byte[0];private int pos,index;private boolean end;
                private boolean load()throws IOException{
                    if(pos<data.length)return true;if(end)return false;
                    int length=in.readInt();if(length<0||length>CHUNK||index==Integer.MAX_VALUE)throw new IOException("备份记录无效");
                    byte[] bytes=in.readNBytes(length+16);if(bytes.length!=length+16)throw new EOFException("备份记录截断");
                    data=crypt(Cipher.DECRYPT_MODE,key,prefix,index++,length,bytes);pos=0;
                    if(length==0){if(in.read()!=-1)throw new IOException("备份末尾有额外数据");end=true;return false;}return true;}
                @Override public int read()throws IOException{return load()?data[pos++]&255:-1;}
                @Override public int read(byte[] b,int off,int len)throws IOException{if(len==0)return 0;if(!load())return -1;int n=Math.min(len,data.length-pos);System.arraycopy(data,pos,b,off,n);pos+=n;return n;}
                @Override public void close()throws IOException{Arrays.fill(key,(byte)0);Arrays.fill(data,(byte)0);in.close();}
            };
        }catch(Exception e){throw new IOException("无法读取加密备份",e);}
    }
}
