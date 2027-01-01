package garden.zoning.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

public final class ZoningBackups {
    private final SharedPreferences live;
    private final File folder;
    private final ZoningExternalBackups external;
    ZoningBackups(Context context) {
        live=context.getSharedPreferences("inventory.v1",Context.MODE_PRIVATE);
        folder=new File(context.getFilesDir(),"backups");
        external=ZoningExternalBackups.get(context);
    }
    private static void require(boolean valid) throws IOException {
        if(!valid) throw new IOException("Недопустимые данные или ошибка записи");
    }
    @JavascriptInterface public String map() { return live.getString("map",null); }
    @JavascriptInterface public boolean saveMap(String json) {
        String before=map();
        boolean saved=live.edit().putString("map",json).commit();
        if(saved&&!Objects.equals(before,json))external.changed();
        return saved;
    }
    @JavascriptInterface public boolean automatic() { return live.getBoolean("automatic",false); }
    @JavascriptInterface public boolean automaticEnabled(boolean enabled) {
        boolean before=automatic();
        boolean saved=live.edit().putBoolean("automatic",enabled).commit();
        if(saved&&before!=enabled)external.changed();
        return saved;
    }
    private String pack() throws Exception {
        Map<String,?> data=live.getAll();
        return ZoningBackupFormat.pack(ZoningBackupFormat.snapshot((String)data.get("map"),(String)data.get("state"),
            Boolean.TRUE.equals(data.get("automatic"))));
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
        try{return ZoningBackupFormat.unpack(text).getJSONObject("map").toString();}catch(Exception e){return null;}
    }
    // SharedPreferences applies edits in memory before commit() reports disk failure.
    // Roll back the exact touched keys on an unsuccessful transaction.
    private boolean commitRestore(SharedPreferences.Editor edit,Map<String,?> before,String... keys){
        if(edit.commit())return true;
        SharedPreferences.Editor rollback=live.edit();
        for(String key:keys){
            Object old=before.get(key);
            if(old instanceof String)rollback.putString(key,(String)old);
            else if(old instanceof Boolean)rollback.putBoolean(key,(Boolean)old);
            else if(old==null)rollback.remove(key);
        }
        rollback.commit();
        return false;
    }
    @JavascriptInterface public boolean restoreLegacy(String text){
        try {
            JSONObject map=ZoningBackupFormat.legacy(text);
            write("restore");
            boolean saved=commitRestore(live.edit().putString("map",map.toString()),live.getAll(),"map");
            if(saved)external.changed();
            return saved;
        }catch(Exception e){return false;}
    }
    @JavascriptInterface public String externalStatus(){return external.status();}
    @JavascriptInterface public boolean externalAutomatic(boolean enabled){return external.setAuto(enabled);}
    @JavascriptInterface public boolean externalWrite(){return external.manual();}
    @JavascriptInterface public void externalRefresh(){external.refresh();}
    @JavascriptInterface public String externalList(){return external.cachedList();}
    @JavascriptInterface public String externalRead(String id){return external.readCopy(id);}
    @JavascriptInterface public boolean restore(String text){
        try{
            JSONObject data=ZoningBackupFormat.unpack(text);
            write("restore");
            Map<String,?> before=live.getAll();
            boolean saved=commitRestore(live.edit().putString("state",data.getJSONArray("inventory").toString())
                .putString("map",data.getJSONObject("map").toString()).putBoolean("automatic",data.getBoolean("automatic"))
                .remove("undo").remove("redo"),before,"state","map","automatic","undo","redo");
            if(saved)external.changed();
            return saved;
        }catch(Exception e){return false;}
    }
}
