package garden.zoning.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;

public final class ZoningBackups {
    private final SharedPreferences live;
    private final File folder;
    ZoningBackups(Context context) {
        live=context.getSharedPreferences("inventory.v1",Context.MODE_PRIVATE);
        folder=new File(context.getFilesDir(),"backups");
    }
    private static void require(boolean valid) throws IOException {
        if(!valid) throw new IOException("Недопустимые данные или ошибка записи");
    }
    @JavascriptInterface public String map() { return live.getString("map",null); }
    @JavascriptInterface public boolean saveMap(String json) {
        return live.edit().putString("map",json).commit();
    }
    @JavascriptInterface public boolean automatic() { return live.getBoolean("automatic",false); }
    @JavascriptInterface public boolean automaticEnabled(boolean enabled) {
        return live.edit().putBoolean("automatic",enabled).commit();
    }
    private JSONObject snapshot() throws Exception {
        JSONObject map=new JSONObject(map());
        map.remove("_undo"); map.remove("_redo");
        return new JSONObject().put("map",map).put("inventory",new JSONArray(live.getString("state","[]")))
            .put("automatic",automatic());
    }
    private static String digest(String value) throws Exception {
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP);
    }
    private String pack() throws Exception {
        String payload=snapshot().toString();
        return new JSONObject().put("format","zoning").put("version",1).put("payload",payload)
            .put("sha256",digest(payload)).toString();
    }
    private static JSONObject unpack(String text) throws Exception {
        JSONObject file=new JSONObject(text);
        require("zoning".equals(file.getString("format")) && file.getInt("version")==1);
        String payload=file.getString("payload");
        require(digest(payload).equals(file.getString("sha256")));
        JSONObject data=new JSONObject(payload);
        data.getJSONObject("map"); data.getBoolean("automatic");
        JSONArray entries=data.getJSONArray("inventory");
        Set<String> ids=new HashSet<>();
        InventoryModel model=new InventoryModel();
        for(int i=0;i<entries.length();i++){
            JSONObject row=entries.getJSONObject(i);
            int w=row.getInt("width"), h=row.getInt("height");
            require(w>0 && h>0 && (long)w*h<=Integer.MAX_VALUE && ids.add(row.getString("id")) && !row.getString("id").isEmpty());
        }
        model.restore(entries.toString());
        for(InventoryModel.Entry entry:model.entries){
            require(entry.shape.cells.length()<=(long)entry.shape.w*entry.shape.h);
            Set<String> path=new HashSet<>();
            InventoryModel.Entry node=entry;
            while(!node.parent.isEmpty()){
                require(path.add(node.id));
                InventoryModel.Entry parent=model.find(node.parent);
                require(parent!=null && parent.grid!=node.grid);
                node=parent;
            }
        }
        return data;
    }
    private String[] names() throws IOException {
        if(!folder.isDirectory())require(folder.mkdirs() || folder.isDirectory());
        String[] result=folder.list((dir,name)->validName(name));
        require(result!=null);
        Arrays.sort(result,Collections.reverseOrder());
        return result;
    }
    private static boolean validName(String name){
        return name!=null && name.matches("[0-9]+-(manual|auto|restore)-[a-f0-9-]{36}\\.json");
    }
    private void write(String kind) throws Exception {
        names();
        String text=pack();
        File temp=File.createTempFile("pending-", ".tmp",folder);
        try {
            try(FileOutputStream stream=new FileOutputStream(temp)){
                stream.write(text.getBytes(StandardCharsets.UTF_8));stream.getFD().sync();
            }
            File target=new File(folder,System.currentTimeMillis()+"-"+kind+"-"+UUID.randomUUID()+".json");
            require(temp.renameTo(target));
        } finally {temp.delete();}
    }
    @JavascriptInterface public String list() {
        try{return new JSONArray(Arrays.asList(names())).toString();}catch(Exception e){return null;}
    }
    @JavascriptInterface public String read(String name) {
        if(!validName(name))return null;
        try(Reader reader=new InputStreamReader(new FileInputStream(new File(folder,name)),StandardCharsets.UTF_8)){
            StringBuilder result=new StringBuilder(); char[] buffer=new char[8192]; int n;
            while((n=reader.read(buffer))!=-1)result.append(buffer,0,n);
            return result.toString();
        }catch(Exception e){return null;}
    }
    @JavascriptInterface public boolean remove(String name){return validName(name) && new File(folder,name).delete();}
    @JavascriptInterface public boolean manual(){try{write("manual");return true;}catch(Exception e){return false;}}
    @JavascriptInterface public boolean beforeRestore(){try{write("restore");return true;}catch(Exception e){return false;}}
    @JavascriptInterface public String exportCurrent(){try{return pack();}catch(Exception e){return null;}}
    @JavascriptInterface public boolean daily(){
        String day=new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).format(new Date());
        if(!automatic() || day.equals(live.getString("day","")))return true;
        try{
            write("auto");
            int count=0;
            for(String name:names())if(name.contains("-auto-") && ++count>10)require(remove(name));
            return live.edit().putString("day",day).commit();
        }catch(Exception e){return false;}
    }
    @JavascriptInterface public String inspect(String text){
        try{return unpack(text).getJSONObject("map").toString();}catch(Exception e){return null;}
    }
    @JavascriptInterface public boolean restore(String text){
        try{
            JSONObject data=unpack(text);
            write("restore");
            return live.edit().putString("state",data.getJSONArray("inventory").toString())
                .putString("map",data.getJSONObject("map").toString()).putBoolean("automatic",data.getBoolean("automatic"))
                .remove("undo").remove("redo").commit();
        }catch(Exception e){return false;}
    }
}
