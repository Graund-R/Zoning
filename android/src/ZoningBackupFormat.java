package garden.zoning.local;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Version 1 format is unchanged; validate all data before any live-state write. */
final class ZoningBackupFormat {
    static final int MAX_BYTES=32*1024*1024;
    private static final String DEFAULT_MAP="{\"img\":null,\"W\":0,\"H\":0,\"zones\":[],\"flags\":[],\"newColor\":\"#2e9e3e\",\"newDays\":14,\"offset\":0,\"seq\":0}";
    static void require(boolean valid) throws IOException {
        if(!valid)throw new IOException("Файл повреждён или имеет несовместимый формат");
    }
    static String digest(String text) throws Exception {
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        // Standard padded Base64, identical to Android Base64.NO_WRAP; works on API 24 too.
        String chars="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder out=new StringBuilder();
        for(int i=0;i<bytes.length;i+=3){
            int a=bytes[i]&255,b=i+1<bytes.length?bytes[i+1]&255:0,c=i+2<bytes.length?bytes[i+2]&255:0;
            out.append(chars.charAt(a>>2)).append(chars.charAt((a<<4|b>>4)&63))
                .append(i+1<bytes.length?chars.charAt((b<<2|c>>6)&63):'=')
                .append(i+2<bytes.length?chars.charAt(c&63):'=');
        }
        return out.toString();
    }
    static JSONObject snapshot(String map,String inventory,boolean automatic) throws Exception {
        JSONObject document=new JSONObject(map==null?DEFAULT_MAP:map);
        document.remove("_undo");document.remove("_redo");
        return new JSONObject().put("map",document)
            .put("inventory",new JSONArray(inventory==null?"[]":inventory)).put("automatic",automatic);
    }
    static String pack(JSONObject data) throws Exception {
        String payload=data.toString();
        return new JSONObject().put("format","zoning").put("version",1)
            .put("payload",payload).put("sha256",digest(payload)).toString();
    }
    static JSONObject unpack(String text) throws Exception {
        require(text!=null && text.length()<=MAX_BYTES);
        JSONObject file=new JSONObject(text);
        require("zoning".equals(file.getString("format"))&&file.getInt("version")==1);
        String payload=file.getString("payload");
        require(digest(payload).equals(file.getString("sha256")));
        JSONObject data=new JSONObject(payload);
        validateMap(data.getJSONObject("map"));
        data.getBoolean("automatic");
        validateInventory(data.getJSONArray("inventory"));
        return data;
    }
    // Same geometry requirements as the original WebView import path. Legacy zones
    // without points/rotation and with x/y instead of cx/cy remain supported.
    static JSONObject legacy(String text) throws Exception {
        require(text!=null && text.length()<=MAX_BYTES);
        JSONObject map=new JSONObject(text);
        require(!map.has("format"));
        validateMap(map);map.remove("_undo");map.remove("_redo");
        if(!color(map.opt("newColor")))map.remove("newColor");
        return map;
    }
    private static boolean number(Object v){return v instanceof Number && Double.isFinite(((Number)v).doubleValue());}
    private static boolean color(Object v){return v instanceof String && ((String)v).matches("#[0-9a-fA-F]{6}");}
    private static boolean has(JSONObject obj,String key){return obj.has(key)&&!obj.isNull(key);}
    private static boolean ring(Object obj) throws JSONException {
        if(!(obj instanceof JSONArray) || ((JSONArray)obj).length()<3)return false;
        JSONArray r=(JSONArray)obj;
        for(int i=0;i<r.length();i++){
            JSONArray p=r.optJSONArray(i);
            if(p==null||p.length()!=2||!number(p.opt(0))||!number(p.opt(1)))return false;
        }
        return true;
    }
    private static boolean frame(JSONObject f) {
        if(f==null)return false;
        for(String k:new String[]{"cx","cy","w","h","rot"})if(!number(f.opt(k)))return false;
        return f.optDouble("w")>0&&f.optDouble("h")>0;
    }
    static void validateMap(JSONObject map) throws Exception {
        JSONArray zones=map.getJSONArray("zones");
        for(String k:new String[]{"offset","W","H","seq","newDays"})if(map.has(k))require(number(map.opt(k)));
        if(has(map,"img")&&!map.optString("img").isEmpty()){
            Object img=map.opt("img");require(img instanceof String);
            String photo=(String)img;int comma=photo.indexOf(',');
            require(comma>0&&photo.substring(0,comma).matches("(?i)data:image/(png|jpeg|webp);base64"));
            int len=photo.length()-comma-1;require(len>0&&len%4==0);
            boolean padding=false;int pads=0;
            for(int i=comma+1;i<photo.length();i++){
                char c=photo.charAt(i);
                if(c=='='){padding=true;require(++pads<=2);}
                else require(!padding&&(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='+'||c=='/'));
            }
        }
        Set<String> ids=new HashSet<>();
        for(int i=0;i<zones.length();i++){
            JSONObject z=zones.getJSONObject(i);
            Object id=z.opt("id");require(id instanceof String && ids.add((String)id));
            require(color(z.opt("color"))&&number(z.opt("w"))&&number(z.opt("h")));
            require(number(has(z,"cx")?z.opt("cx"):z.opt("x"))&&number(has(z,"cy")?z.opt("cy"):z.opt("y")));
            if(has(z,"points"))require(ring(z.opt("points")));
            if(has(z,"parts")||has(z,"rings")||has(z,"mergeBase")){
                require(frame(z)&&frame(z.optJSONObject("mergeBase")));
                JSONArray rings=z.getJSONArray("rings"),parts=z.getJSONArray("parts");
                require(rings.length()>0&&parts.length()>=2);
                for(int j=0;j<rings.length();j++)require(ring(rings.opt(j)));
                for(int j=0;j<parts.length();j++){
                    JSONObject p=parts.getJSONObject(j);
                    require(frame(p)&&ring(p.opt("points"))&&color(p.opt("color")));
                }
            }
        }
        if(map.has("flags")){
            JSONArray flags=map.getJSONArray("flags");
            for(int i=0;i<flags.length();i++){
                JSONObject f=flags.getJSONObject(i);require(f.opt("date") instanceof String);
                for(String k:new String[]{"x","y"})require(number(f.opt(k))&&f.optDouble(k)>=0&&f.optDouble(k)<=1);
            }
        }
    }
    private static void validateInventory(JSONArray entries) throws Exception {
        Set<String> ids=new HashSet<>();
        InventoryModel model=new InventoryModel();long totalCells=0;
        for(int i=0;i<entries.length();i++){
            JSONObject row=entries.getJSONObject(i);int w=row.getInt("width"),h=row.getInt("height");
            require(w>0&&h>0&&(long)w*h<=10000000&&(totalCells+=(long)w*h)<=50000000&&ids.add(row.getString("id"))&&!row.getString("id").isEmpty());
            require(row.getJSONArray("mask").length()<=((long)w*h+63)/64);
        }
        model.restore(entries.toString());
        for(InventoryModel.Entry entry:model.entries){
            require(entry.shape.cells.length()<=(long)entry.shape.w*entry.shape.h);
            Set<String> path=new HashSet<>();InventoryModel.Entry node=entry;
            while(!node.parent.isEmpty()){
                require(path.add(node.id));
                InventoryModel.Entry parent=model.find(node.parent);
                require(parent!=null&&parent.grid!=node.grid);node=parent;
            }
        }
    }
    static byte[] read(InputStream input) throws IOException {
        if(input==null)throw new IOException("Провайдер не открыл файл");
        try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];int count;
            while((count=in.read(buf))!=-1){
                if(count>MAX_BYTES-out.size())throw new IOException("Копия слишком большая (более 32 МБ)");
                out.write(buf,0,count);
            }
            return out.toByteArray();
        }
    }
}
