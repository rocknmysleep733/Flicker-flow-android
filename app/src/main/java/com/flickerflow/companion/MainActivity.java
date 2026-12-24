package com.flickerflow.companion;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import com.chaquo.python.PyObject;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String APP_URL="https://flicker-flow-18b7acc1.base44.app";
    private WebView webView;
    private PyObject bridge;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private boolean patternRunning=false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF090B0E);
        getWindow().setNavigationBarColor(0xFF090B0E);
        if(!Python.isStarted()) Python.start(new AndroidPlatform(this));
        bridge=Python.getInstance().getModule("cync_bridge");
        webView=new WebView(this);
        webView.setBackgroundColor(0xFF090B0E);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.addJavascriptInterface(new FlickerNative(),"FlickerFlowNative");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r){
                String host=r.getUrl().getHost();
                return host==null || !host.equals("flicker-flow-18b7acc1.base44.app");
            }
            @Override public void onPageFinished(WebView v,String url){publishStatus();}
        });
        setContentView(webView);
        webView.loadUrl(APP_URL);
    }

    private void connectDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        int p=(int)(20*getResources().getDisplayMetrics().density); box.setPadding(p,p/2,p,0);
        TextView warning=new TextView(this);
        warning.setText("Cync allows one active cloud client per account. Connecting may temporarily disconnect the official Cync app or another integration using this account. Your password stays in memory only and is not saved.");
        box.addView(warning);
        EditText email=new EditText(this); email.setSingleLine(true); email.setHint("Cync account email"); box.addView(email);
        EditText password=new EditText(this); password.setSingleLine(true); password.setHint("Cync password"); password.setInputType(129); box.addView(password);
        new AlertDialog.Builder(this).setTitle("Connect Cync").setView(box).setNegativeButton("Cancel",null)
            .setPositiveButton("Connect",(d,w)->{
                String e=email.getText().toString().trim(), pw=password.getText().toString();
                if(e.isEmpty()||pw.isEmpty()){toast("Enter your Cync email and password.");return;}
                callPython("login",new String[]{e,pw},this::handleLogin);
            }).show();
    }

    private void handleLogin(String raw){
        try{
            JSONObject r=new JSONObject(raw);
            if(r.optBoolean("two_factor_required")){
                EditText code=new EditText(this); code.setSingleLine(true); code.setHint("Email verification code");
                new AlertDialog.Builder(this).setTitle("Cync verification").setMessage("Enter the code Cync emailed to you.")
                    .setView(code).setNegativeButton("Cancel",null)
                    .setPositiveButton("Verify",(d,w)->callPython("verify_two_factor",
                        new String[]{code.getText().toString().trim()},this::handleLogin)).show();
                return;
            }
            if(!r.optBoolean("connected")){toast(r.optString("message","Cync connection failed."));publishStatus();return;}
            showDevices(r.optJSONArray("devices"));
        }catch(Exception e){toast("Could not read Cync response: "+e.getMessage());}
    }

    private void showDevices(JSONArray devices){
        if(devices==null||devices.length()==0){toast("No supported dimmers found. A Wi-Fi-connected Cync device is required in this home.");publishStatus();return;}
        String[] labels=new String[devices.length()],ids=new String[devices.length()];
        for(int i=0;i<devices.length();i++){
            JSONObject d=devices.optJSONObject(i);
            labels[i]=d.optString("name")+" · "+d.optInt("brightness")+"%"+(d.optBoolean("online")?"":" · offline");
            ids[i]=d.optString("id");
        }
        new AlertDialog.Builder(this).setTitle("Choose a dimmer").setItems(labels,(d,which)->
            callPython("select_device",new String[]{ids[which]},result->{publishStatus();toast("Cync dimmer selected.");}))
            .setNegativeButton("Cancel",null).show();
    }

    private interface ResultCallback{void done(String value);}
    private void callPython(String fn,String[] args,ResultCallback cb){
        worker.execute(()->{
            try{
                String result=bridge.callAttr(fn,(Object[])args).toString();
                runOnUiThread(()->cb.done(result));
            }catch(Exception e){runOnUiThread(()->toast("Cync error: "+e.getMessage()));}
        });
    }

    private void publishStatus(){
        worker.execute(()->{
            try{
                String json=bridge.callAttr("get_status").toString();
                String quoted=JSONObject.quote(json);
                runOnUiThread(()->{if(webView!=null)webView.evaluateJavascript(
                    "window.dispatchEvent(new CustomEvent('flicker-native-status',{detail:JSON.parse("+quoted+")}));",null);});
            }catch(Exception ignored){}
        });
    }

    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}

    private class FlickerNative{
        @JavascriptInterface public void connectCync(){runOnUiThread(()->connectDialog());}
        @JavascriptInterface public String getStatus(){
            try{return bridge.callAttr("get_status").toString();}catch(Exception e){return "{\"connected\":false}";}
        }
        @JavascriptInterface public void startPattern(String json){
            patternRunning=true;runOnUiThread(()->getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            callPython("start_pattern",new String[]{json},result->{
                try{JSONObject r=new JSONObject(result);if(!r.optBoolean("ok"))toast(r.optString("message","Pattern failed."));}
                catch(Exception ignored){}
            });
        }
        @JavascriptInterface public void updatePattern(String json){callPython("update_pattern",new String[]{json},r->{});}
        @JavascriptInterface public void stopPattern(){
            patternRunning=false;runOnUiThread(()->getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            callPython("stop_pattern",new String[]{},r->{});
        }
        @JavascriptInterface public void setBrightness(int value){
            callPython("set_brightness",new String[]{String.valueOf(value)},result->{
                publishStatus();
                try{JSONObject r=new JSONObject(result);if(!r.optBoolean("ok"))toast(r.optString("message","Brightness failed."));}
                catch(Exception ignored){}
            });
        }
    }

    @Override public void onBackPressed(){if(webView!=null&&webView.canGoBack())webView.goBack();else super.onBackPressed();}
    @Override protected void onDestroy(){
        if(patternRunning){try{bridge.callAttr("stop_pattern");}catch(Exception ignored){}}
        worker.execute(()->{try{bridge.callAttr("shutdown");}catch(Exception ignored){}});
        if(webView!=null)webView.destroy();worker.shutdown();super.onDestroy();
    }
}