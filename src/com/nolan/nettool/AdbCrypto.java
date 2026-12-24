package com.nolan.nettool;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import javax.crypto.Cipher;

/** ADB AUTH crypto: SHA1 DigestInfo signing + Android RSAPublicKey encoding. Pure Java. */
public final class AdbCrypto {
    private static final byte[] SHA1_DIGEST_INFO = {
        0x30,0x21,0x30,0x09,0x06,0x05,0x2b,0x0e,0x03,0x02,0x1a,0x05,0x00,0x04,0x14
    };
    private AdbCrypto(){}

    public static byte[] signToken(KeyPair kp, byte[] token) throws Exception {
        byte[] data = new byte[SHA1_DIGEST_INFO.length + token.length];
        System.arraycopy(SHA1_DIGEST_INFO,0,data,0,SHA1_DIGEST_INFO.length);
        System.arraycopy(token,0,data,SHA1_DIGEST_INFO.length,token.length);
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.ENCRYPT_MODE, kp.getPrivate());
        return c.doFinal(data);
    }

    /** Android adb public key blob (524 bytes for RSA-2048), base64 + " name\0" payload. */
    public static byte[] publicKeyPayload(KeyPair kp, String name) {
        RSAPublicKey pub = (RSAPublicKey) kp.getPublic();
        BigInteger n = pub.getModulus();
        int words = 64; // 2048 bit
        BigInteger r = BigInteger.ONE.shiftLeft(2048);
        BigInteger rr = r.multiply(r).mod(n);
        // n0inv = -n^{-1} mod 2^32
        BigInteger mod32 = BigInteger.ONE.shiftLeft(32);
        BigInteger nLow = n.mod(mod32);
        BigInteger inv = modInverse(nLow, mod32);
        long n0inv = mod32.subtract(inv).mod(mod32).longValue();
        ByteBuffer buf = ByteBuffer.allocate(4 + 4 + words*4 + words*4 + 4);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(words);
        buf.putInt((int)n0inv);
        putWords(buf, n, words);
        putWords(buf, rr, words);
        buf.putInt(pub.getPublicExponent().intValue());
        String b64 = base64(buf.array());
        String payload = b64 + " " + name + "\0";
        try { return payload.getBytes("UTF-8"); } catch(Exception e){ return payload.getBytes(); }
    }
    private static void putWords(ByteBuffer buf, BigInteger v, int words){
        for(int i=0;i<words;i++){
            buf.putInt(v.shiftRight(i*32).intValue());
        }
    }
    private static BigInteger modInverse(BigInteger a, BigInteger m){
        // extended Eucldiean, a odd, m power of two
        BigInteger x0=BigInteger.ZERO, x1=BigInteger.ONE, aa=a, mm=m;
        while(aa.compareTo(BigInteger.ONE)>0){
            BigInteger q=aa.divide(mm);
            BigInteger t=mm; mm=aa.mod(mm); aa=t;
            t=x0; x0=x1.subtract(q.multiply(x0)); x1=t;
        }
        if(x1.signum()<0) x1=x1.add(m);
        return x1;
    }
    private static final char[] B64="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    public static String base64(byte[] in){
        StringBuilder sb=new StringBuilder();
        for(int i=0;i<in.length;i+=3){
            int b0=in[i]&0xff, b1=i+1<in.length?in[i+1]&0xff:0, b2=i+2<in.length?in[i+2]&0xff:0;
            sb.append(B64[b0>>2]); sb.append(B64[((b0&3)<<4)|(b1>>4)]);
            sb.append(i+1<in.length?B64[((b1&15)<<2)|(b2>>6)]:'=');
            sb.append(i+2<in.length?B64[b2&63]:'=');
        }
        return sb.toString();
    }
}
