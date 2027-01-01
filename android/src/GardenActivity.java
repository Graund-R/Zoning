package garden.zoning.local;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.database.Cursor;
import android.provider.OpenableColumns;
import java.security.MessageDigest;
import java.util.Arrays;
import android.webkit.*;
import android.widget.Toast;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class GardenActivity extends Activity {
    private static final String PAGE = "https://zoning.local/index.html";
    private static final String UPDATES = "https://github.com/Graund-R/Zoning/tree/main/downloads";
    private WebView web;
    private ValueCallback<Uri[]> files;
    private File exportFile;
    private volatile boolean exportBusy;
    private ZoningExternalBackups external;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(0xff244536);
        web = new WebView(this);
        setContentView(web);
        external=ZoningExternalBackups.get(this);
        web.addJavascriptInterface(new ZoningBackups(this),"ZoningBackups");
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        exportFile = new File(getCacheDir(), "garden-export.json");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                if (PAGE.equals(req.getUrl().toString())) {
                    try { return new WebResourceResponse("text/html","UTF-8",getAssets().open("index.html")); }
                    catch (IOException ignored) {}
                }
                if ("https://zoning.local/vendor/polygon-clipping.js".equals(req.getUrl().toString())) {
                    try { return new WebResourceResponse("application/javascript","UTF-8",getAssets().open("vendor/polygon-clipping.js")); }
                    catch (IOException ignored) {}
                }
                return super.shouldInterceptRequest(v, req);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                if (req.isForMainFrame() && "https://zoning.local/inventories".equals(req.getUrl().toString())) {
                    startActivity(new Intent(GardenActivity.this, InventoryActivity.class));
                    return true;
                }
                if (req.isForMainFrame() && UPDATES.equals(req.getUrl().toString()))
                    startActivity(new Intent(Intent.ACTION_VIEW, req.getUrl()));
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (files != null) files.onReceiveValue(null);
                files = cb;
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
                String[] types = params.getAcceptTypes();
                picker.setType(types.length > 0 && types[0].startsWith("image/") ? "image/*" : "*/*");
                startActivityForResult(picker,1);
                return true;
            }
            @Override public boolean onJsPrompt(WebView v, String url, String message, String value, JsPromptResult result) {
                if(!PAGE.equals(url))return false;
                if("zoning-choose-folder".equals(message)){
                    try {
                        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                        startActivityForResult(picker,3);
                    }catch(Exception e){Toast.makeText(GardenActivity.this,"Не удалось открыть выбор папки",Toast.LENGTH_LONG).show();}
                    result.confirm("");return true;
                }
                if (!"zoning-export".equals(message)) return false;
                if(exportBusy){Toast.makeText(GardenActivity.this,"Предыдущая копия ещё записывается",Toast.LENGTH_SHORT).show();result.confirm("");return true;}
                exportBusy=true;
                try {
                    byte[] content=value.getBytes(StandardCharsets.UTF_8);
                    if(content.length>ZoningBackupFormat.MAX_BYTES)throw new IOException("Слишком большой файл");
                    try(OutputStream out=new FileOutputStream(exportFile)){out.write(content);}
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE,"Zoning-"+new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss",java.util.Locale.ROOT).format(new java.util.Date())+".json"),2);
                } catch (Exception e) { exportBusy=false;exportFile.delete();exportError(); }
                result.confirm("");
                return true;
            }
        });
        web.loadUrl(PAGE);
    }
    private void exportError() {Toast.makeText(this,"Внешний файл не подтверждён: проверь доступ и свободное место",Toast.LENGTH_LONG).show();}
    private byte[] digest(InputStream input) throws Exception{
        if(input==null)throw new IOException("Провайдер не открыл файл");
        try(InputStream in=input){
            MessageDigest hash=MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[8192];int n;
            while((n=in.read(bytes))!=-1)hash.update(bytes,0,n);
            return hash.digest();
        }
    }
    private String displayName(Uri uri){
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&c.getString(0)!=null)return c.getString(0);
        }catch(Exception ignored){}
        return "выбранный JSON";
    }
    @Override protected void onPause(){if(external!=null)external.flush();super.onPause();}
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (request == 1 && files != null) {
            files.onReceiveValue(uri == null ? null : new Uri[]{uri});
            files = null;
        }
        if(request==3){
            external.selected(uri,data==null?0:data.getFlags());
            return;
        }
        if (request == 2) {
            if(uri==null){
                exportBusy=false;exportFile.delete();
                Toast.makeText(this,"Сохранение внешнего файла отменено",Toast.LENGTH_SHORT).show();
                return;
            }
            // Keep the expensive write/readback off the Activity thread.
            exportBusy=true;
            new Thread(()->{
                try {
                    byte[] expected=digest(new FileInputStream(exportFile));
                    try(InputStream in=new FileInputStream(exportFile);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        if(out==null)throw new IOException("Не удалось открыть внешний файл");
                        byte[] buf=new byte[8192];int read;
                        while((read=in.read(buf))!=-1)out.write(buf,0,read);
                        out.flush();
                    }
                    if(!Arrays.equals(expected,digest(getContentResolver().openInputStream(uri))))throw new IOException("Проверка записи не пройдена");
                    String name=displayName(uri);
                    runOnUiThread(()->Toast.makeText(this,"Внешняя копия записана и проверена: "+name,Toast.LENGTH_LONG).show());
                }catch(Exception e){runOnUiThread(this::exportError);}
                finally{exportFile.delete();exportBusy=false;}
            },"zoning-export").start();
        }
    }
}
