package garden.zoning.local;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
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

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(0xff244536);
        web = new WebView(this);
        setContentView(web);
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
                if (!PAGE.equals(url) || !"zoning-export".equals(message)) return false;
                try (OutputStream out = new FileOutputStream(exportFile)) {
                    out.write(value.getBytes(StandardCharsets.UTF_8));
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE,"Zoning-"+new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT).format(new java.util.Date())+".json"),2);
                } catch (IOException e) { exportError(); }
                result.confirm("");
                return true;
            }
        });
        web.loadUrl(PAGE);
    }
    private void exportError() {Toast.makeText(this,"Не удалось сохранить файл",Toast.LENGTH_LONG).show();}
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (request == 1 && files != null) {
            files.onReceiveValue(uri == null ? null : new Uri[]{uri});
            files = null;
        }
        if (request == 2) {
            if (uri != null) try (InputStream in = new FileInputStream(exportFile);
                                  OutputStream out = getContentResolver().openOutputStream(uri,"wt")) {
                byte[] buf = new byte[8192];
                int read;
                while ((read=in.read(buf))!=-1) out.write(buf,0,read);
            } catch (Exception e) { exportError(); }
            exportFile.delete();
        }
    }
}
