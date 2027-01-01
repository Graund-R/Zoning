package garden.zoning.local;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** External, explicitly selected SAF folder. Never writes to app-specific storage. */
final class ZoningExternalBackups {
    private static ZoningExternalBackups instance;
    static synchronized ZoningExternalBackups get(Context context){
        if(instance==null)instance=new ZoningExternalBackups(context.getApplicationContext());
        return instance;
    }
    private final ContentResolver resolver;
    private final SharedPreferences live,settings;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final AtomicLong revision=new AtomicLong();
    private ScheduledFuture<?> pendingAuto;
    private long autoGeneration;
    private volatile boolean busy=false,autoPending=false;
    private volatile String message="",error="",listError="",list="[]";
    private ZoningExternalBackups(Context context){
        resolver=context.getContentResolver();
        live=context.getSharedPreferences("inventory.v1",Context.MODE_PRIVATE);
        settings=context.getSharedPreferences("zoning.external.v1",Context.MODE_PRIVATE);
    }
    private Uri folder(){String value=settings.getString("tree","");return value.isEmpty()?null:Uri.parse(value);}
    private boolean automatic(){return settings.getBoolean("auto",false);}
    private void update(){revision.incrementAndGet();}
    private void failed(String text){error=text;message="";update();}
    private String detail(Exception e){
        if(e instanceof SecurityException)return "Доступ к папке потерян. Выбери папку заново.";
        String s=e.getMessage();
        return s!=null&&s.length()<=180&&!s.contains("content://")?s:"Проверь доступ к папке и свободное место.";
    }
    private boolean grant(Uri tree){
        if(tree==null)return false;
        for(UriPermission permission:resolver.getPersistedUriPermissions())
            if(tree.equals(permission.getUri())&&permission.isReadPermission()&&permission.isWritePermission())return true;
        return false;
    }
    private Uri root(Uri tree){return DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));}
    private Uri document(Uri tree,String id){return DocumentsContract.buildDocumentUriUsingTree(tree,id);}
    private void requireAccess(Uri tree){
        if(!grant(tree))throw new SecurityException("Нет постоянного доступа к папке");
    }
    private void rejectPrivateFolder(Uri tree) throws IOException {
        if(tree==null||!DocumentsContract.isTreeUri(tree))throw new IOException("Выбери папку, а не файл");
        String id=DocumentsContract.getTreeDocumentId(tree).toLowerCase(Locale.ROOT);
        if(id.matches(".*(^|[:/])android/(data|obb|media)(/.*)?$")||id.startsWith("raw:/data/"))
            throw new IOException("Выбери обычную папку, например Documents/Zoning, вне Android/data");
    }
    private String folderName(Uri tree) throws Exception {
        rejectPrivateFolder(tree);requireAccess(tree);
        try(Cursor c=resolver.query(root(tree),new String[]{Document.COLUMN_DISPLAY_NAME,Document.COLUMN_FLAGS,Document.COLUMN_MIME_TYPE},null,null,null)){
            if(c==null||!c.moveToFirst()||!Document.MIME_TYPE_DIR.equals(c.getString(2)))
                throw new IOException("Не удалось открыть выбранную папку");
            if((c.getLong(1)&Document.FLAG_DIR_SUPPORTS_CREATE)==0)
                throw new IOException("В выбранной папке нельзя создавать файлы");
            String id=DocumentsContract.getTreeDocumentId(tree),name=c.getString(0);
            if("com.android.externalstorage.documents".equals(tree.getAuthority())){
                if(id.startsWith("primary:"))return "Внутренняя память / "+id.substring(8);
                return "Накопитель "+id.replace(":"," / ");
            }
            return name+" (провайдер папок)";
        }
    }
    // Called only for a user-selected document tree, with the flags returned by SAF.
    void selected(Uri tree,int flags){
        if(tree==null){message="Выбор папки отменён";update();return;}
        try {
            rejectPrivateFolder(tree);
            int access=flags&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if(access!=(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                throw new SecurityException("Требуется доступ на чтение и запись");
            resolver.takePersistableUriPermission(tree,access);
        }catch(Exception e){failed("Папка не настроена: "+detail(e));return;}
        worker.execute(()->{
            busy=true;update();Uri old=folder();
            try{
                String label=folderName(tree);
                SharedPreferences.Editor edit=settings.edit().putString("tree",tree.toString()).putString("label",label);
                if(!tree.equals(old))edit.remove("lastName").remove("lastTime").remove("lastHash").remove("lastId");
                if(!edit.commit())throw new IOException("Не удалось сохранить выбор папки");
                error="";message="Папка выбрана. Запиши первую внешнюю копию.";
                list="[]";scan(tree);
                if(old!=null&&!old.equals(tree)){
                    try{resolver.releasePersistableUriPermission(old,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);}catch(Exception ignored){}
                }
                if(automatic())changed();
            }catch(Exception e){
                failed("Не удалось выбрать папку: "+detail(e));
                if(!tree.equals(old))try{resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);}catch(Exception ignored){}
            }finally{busy=false;update();}
        });
    }
    String status(){
        try{
            Uri tree=folder();boolean access=grant(tree);
            return new JSONObject().put("configured",tree!=null).put("access",access).put("folder",settings.getString("label",""))
                .put("automatic",automatic()).put("busy",busy).put("pending",autoPending)
                .put("lastName",settings.getString("lastName","")).put("lastTime",settings.getLong("lastTime",0))
                .put("message",message).put("error",tree!=null&&!access?"Доступ к внешней папке потерян. Выбери её заново.":error)
                .put("listError",listError).put("revision",revision.get()).toString();
        }catch(Exception e){return "{\"configured\":false,\"error\":\"Не удалось проверить внешнее хранилище\"}";}
    }
    synchronized boolean setAuto(boolean enabled){
        if(enabled&&!grant(folder())){failed("Сначала выбери доступную внешнюю папку.");return false;}
        if(!settings.edit().putBoolean("auto",enabled).commit())return false;
        if(enabled)changed();
        else{
            autoGeneration++;
            if(pendingAuto!=null)pendingAuto.cancel(false);
            autoPending=false;
        }
        update();return true;
    }
    // Debounce meaningful map/inventory commits. No background service, network or alarm.
    synchronized void changed(){schedule(850);}
    synchronized void flush(){if(autoPending)schedule(0);}
    private void schedule(long delay){
        if(!automatic()||folder()==null)return;
        if(pendingAuto!=null)pendingAuto.cancel(false);
        long ticket=++autoGeneration;autoPending=true;update();
        pendingAuto=worker.schedule(()->{
            synchronized(this){if(ticket!=autoGeneration)return;autoPending=false;pendingAuto=null;}
            if(automatic())write(true);
        },delay,TimeUnit.MILLISECONDS);
    }
    boolean manual(){
        if(!grant(folder())){failed("Сначала выбери доступную внешнюю папку.");return false;}
        message="Запись внешней копии поставлена в очередь.";error="";update();
        worker.execute(()->write(false));return true;
    }
    private static String timestamp(){return new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS",Locale.ROOT).format(new Date());}
    private String installation(){
        String id=settings.getString("installation","");
        if(id.isEmpty()){
            id=UUID.randomUUID().toString();
            if(!settings.edit().putString("installation",id).commit())throw new IllegalStateException("Не удалось сохранить идентификатор копий");
        }
        return id;
    }
    private boolean relevant(String name){
        return name!=null&&(name.matches("(?i)Zoning-.*\\.json")||name.equalsIgnoreCase("ogorod.json"));
    }
    private static final class Doc {
        final String id,name;final long modified,size;
        Doc(String id,String name,long modified,long size){this.id=id;this.name=name;this.modified=modified;this.size=size;}
    }
    private List<Doc> files(Uri tree) throws Exception {
        requireAccess(tree);List<Doc> docs=new ArrayList<>();
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_SIZE,Document.COLUMN_MIME_TYPE};
        try(Cursor c=resolver.query(children,columns,null,null,null)){
            if(c==null)throw new IOException("Не удалось прочитать список папки");
            while(c.moveToNext())if(relevant(c.getString(1))&&!Document.MIME_TYPE_DIR.equals(c.getString(4)))
                docs.add(new Doc(c.getString(0),c.getString(1),c.getLong(2),c.getLong(3)));
        }
        docs.sort((a,b)->{int n=Long.compare(b.modified,a.modified);return n!=0?n:b.name.compareTo(a.name);});
        return docs;
    }
    private Doc find(List<Doc> docs,String id){for(Doc d:docs)if(d.id.equals(id))return d;return null;}
    private final class SafStore implements VerifiedExternalCopy.Store {
        final Uri tree; SafStore(Uri tree){this.tree=tree;}
        public String create(String name) throws Exception{
            Uri created=DocumentsContract.createDocument(resolver,root(tree),"application/json",name);
            return created==null?null:DocumentsContract.getDocumentId(created);
        }
        public void write(String id,byte[] content) throws Exception{
            try(OutputStream out=resolver.openOutputStream(document(tree,id),"wt")){
                if(out==null)throw new IOException("Провайдер не открыл файл для записи");
                out.write(content);out.flush();
            }
        }
        public byte[] read(String id) throws Exception{return ZoningBackupFormat.read(resolver.openInputStream(document(tree,id)));}
        public void delete(String id) throws Exception{
            if(!DocumentsContract.deleteDocument(resolver,document(tree,id)))throw new IOException("Не удалось удалить свою старую автокопию");
        }
    }
    private String actualName(Uri tree,String id) throws Exception{
        try(Cursor c=resolver.query(document(tree,id),new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)){
            if(c==null||!c.moveToFirst()||c.getString(0)==null)throw new IOException("Не удалось проверить имя записанного файла");
            return c.getString(0);
        }
    }
    private String ownedKey(Uri tree) throws Exception{return "auto-owned-"+ZoningBackupFormat.digest(tree.toString());}
    private void recordAndRotate(Uri tree,String id,String name) throws Exception{
        String key=ownedKey(tree);
        JSONArray tracked=new JSONArray(settings.getString(key,"[]"));
        tracked.put(new JSONObject().put("id",id).put("name",name));
        // Record ownership before attempting cleanup; this is never inferred from an arbitrary filename.
        if(!settings.edit().putString(key,tracked.toString()).commit())throw new IOException("Не удалось записать список собственных автокопий");
        List<Doc> listed=files(tree);List<String> own=new ArrayList<>();Set<String> present=new HashSet<>();
        for(int i=0;i<tracked.length();i++){
            JSONObject row=tracked.getJSONObject(i);String docId=row.getString("id"),docName=row.getString("name");
            Doc actual=find(listed,docId);
            if(actual!=null&&docName.equals(actual.name)&&docName.contains("-auto-")&&docName.contains(installation())){
                own.add(docId);present.add(docId);
            }
        }
        SafStore store=new SafStore(tree);
        Set<String> removed=new HashSet<>();
        Exception failure=null;
        for(String old:VerifiedExternalCopy.oldestOwnAutos(own,present,5)){
            try{store.delete(old);removed.add(old);}catch(Exception e){failure=e;}
        }
        JSONArray kept=new JSONArray();
        for(int i=0;i<tracked.length();i++){
            JSONObject row=tracked.getJSONObject(i);String docId=row.getString("id");
            if(present.contains(docId)&&!removed.contains(docId))kept.put(row);
        }
        if(!settings.edit().putString(key,kept.toString()).commit())throw new IOException("Не удалось обновить список автокопий");
        if(failure!=null)throw failure;
    }
    private void write(boolean auto){
        busy=true;error="";message="Запись и проверка внешней копии…";update();
        Uri tree=folder();
        try{
            requireAccess(tree);
            Map<String,?> data=live.getAll();
            JSONObject snapshot=ZoningBackupFormat.snapshot((String)data.get("map"),(String)data.get("state"),Boolean.TRUE.equals(data.get("automatic")));
            String text=ZoningBackupFormat.pack(snapshot);
            ZoningBackupFormat.unpack(text);
            String hash=new JSONObject(text).getString("sha256");
            if(auto&&hash.equals(settings.getString("lastHash",""))&&find(files(tree),settings.getString("lastId",""))!=null){
                message="Изменений для новой внешней копии нет.";return;
            }
            String name="Zoning-"+timestamp()+"-"+(auto?"auto":"manual")+"-"+installation()+"-"+UUID.randomUUID().toString().substring(0,8)+".json";
            String id=VerifiedExternalCopy.write(new SafStore(tree),name,text.getBytes(StandardCharsets.UTF_8));
            // Resolve the provider's actual display name, not merely the requested title.
            String verifiedName=actualName(tree,id);
            if(!settings.edit().putString("lastName",verifiedName).putString("lastId",id).putString("lastHash",hash)
                .putLong("lastTime",System.currentTimeMillis()).commit())
                throw new IOException("Файл записан и проверен, но не удалось сохранить сведения о нём");
            message="Внешняя копия записана и проверена: "+verifiedName;
            if(auto)try{recordAndRotate(tree,id,verifiedName);}catch(Exception e){
                error="Копия сохранена, но не удалось убрать лишние собственные автокопии: "+detail(e);
            }
            scan(tree);
        }catch(Exception e){failed("Внешняя копия не подтверждена: "+detail(e));}
        finally{busy=false;update();}
    }
    private void scan(Uri tree){
        try{
            JSONArray result=new JSONArray();
            for(Doc doc:files(tree))result.put(new JSONObject().put("id",doc.id).put("name",doc.name)
                .put("date",doc.modified).put("size",doc.size));
            list=result.toString();listError="";
        }catch(Exception e){list="[]";listError="Не удалось проверить список внешних копий: "+detail(e);}
        update();
    }
    void refresh(){worker.execute(()->scan(folder()));}
    String cachedList(){return list;}
    String readCopy(String id){
        try{
            Uri tree=folder();requireAccess(tree);
            if(id==null||find(files(tree),id)==null)throw new IOException("Файл не найден в выбранной папке");
            return new String(new SafStore(tree).read(id),StandardCharsets.UTF_8);
        }catch(Exception e){failed("Не удалось открыть внешнюю копию: "+detail(e));return null;}
    }
}
