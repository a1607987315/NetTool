package com.nolan.nettool;
import java.security.MessageDigest;
/** ZTE set-top box ADB dynamic password: abs(javaHashCode(upperMD5("open_ADB"+random+"@"+mac+"ZTE_ENCRYPT"))) */
public final class ZteAdbCalc {
    public static String normalizeMac(String mac){
        String s=mac.trim().toUpperCase().replace('-',':').replace(" ","");
        if(s.matches("[0-9A-F]{12}")){
            StringBuilder b=new StringBuilder();
            for(int i=0;i<12;i+=2){ if(i>0)b.append(':'); b.append(s.substring(i,i+2)); }
            return b.toString();
        }
        return s;
    }
    public static String tier(String random){
        return (random.contains("C")||random.contains("c")) ? "20180207" : "20170106";
    }
    public static int calc(String mac,String random) throws Exception{
        String s="open_ADB"+random.trim()+"@"+normalizeMac(mac)+"ZTE_ENCRYPT";
        byte[] d=MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"));
        StringBuilder hex=new StringBuilder();
        for(byte b:d) hex.append(String.format("%02X",b&0xff));
        int h=0;
        for(int i=0;i<hex.length();i++) h=31*h+hex.charAt(i);
        return h==Integer.MIN_VALUE?h:Math.abs(h);
    }
}
