package org.pebbleos.wear;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.graphics.Bitmap;
import android.view.ViewGroup;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/** Opt-in screenshot controller, separate from the normal JUnit suite. */
public final class GalleryInstrumentation extends Instrumentation {
    private MainActivity activity;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    @Override public void onStart() {
        try {
            var context=getTargetContext();
            activity=(MainActivity)startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            File command=new File(context.getFilesDir(),"gallery-command.json");command.delete();
            File result=new File(context.getFilesDir(),"gallery-result.json");
            result.delete();
            File directory=new File(context.getFilesDir(),"gallery");directory.mkdirs();
            int last=-1;
            long deadline=SystemClock.elapsedRealtime()+3600000;
            while(SystemClock.elapsedRealtime()<deadline) {
                if(!command.isFile()) { SystemClock.sleep(100);continue; }
                JSONObject request=new JSONObject(new String(Files.readAllBytes(command.toPath()),java.nio.charset.StandardCharsets.UTF_8));
                int id=request.getInt("id");
                if(id==last) { SystemClock.sleep(100);continue; }
                last=id;
                JSONObject reply=new JSONObject().put("id",id);
                try {
                    String action=request.getString("action");
                    if(action.equals("quit")) break;
                    if(action.equals("key")) {
                        int key=request.getInt("key");RuntimeBridge.INSTANCE.key(key,true);SystemClock.sleep(120);RuntimeBridge.INSTANCE.key(key,false);SystemClock.sleep(500);
                    } else if(action.equals("options")) {
                        runOnMainSync(()->((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0).performLongClick());SystemClock.sleep(500);
                    } else if(action.equals("install")) {
                        String name=request.getString("file");if(!name.matches("[A-Za-z0-9_-]+\\.pbw"))throw new IOException("Invalid fixture");
                        byte[] bytes=Files.readAllBytes(new File(context.getFilesDir(),"inbox/"+name).toPath());
                        if(!RuntimeBridge.INSTANCE.installAsync(bytes).get(30,TimeUnit.SECONDS))throw new IOException("Install failed");
                        SystemClock.sleep(1200);
                    } else if(action.equals("ambientMode")) {
                        context.getSharedPreferences("runtime",0).edit().putBoolean("faceAmbient",request.getBoolean("snapshot")).commit();
                    } else if(action.equals("restart")) {
                        RuntimeBridge.INSTANCE.retry();SystemClock.sleep(80);
                    } else if(action.equals("stopWorker")) {
                        RuntimeBridge.INSTANCE.stopWorker();SystemClock.sleep(500);
                    } else if(action.equals("capture")) {
                        String name=request.getString("file");if(!name.matches("[A-Za-z0-9_-]+\\.png"))throw new IOException("Invalid screenshot");
                        Bitmap bitmap=getUiAutomation().takeScreenshot();
                        try(OutputStream output=new FileOutputStream(new File(directory,name))) { bitmap.compress(Bitmap.CompressFormat.PNG,100,output); }
                        bitmap.recycle();
                    } else if(action.equals("status")) {
                        reply.put("runtime",RuntimeBridge.INSTANCE.diagnostics());
                    } else throw new IOException("Unknown command");
                    reply.put("ok",true);
                } catch(Exception error) { reply.put("ok",false).put("error",error.toString()); }
                Files.write(result.toPath(),reply.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            finish(0,new Bundle());
        } catch(Exception error) { Bundle result=new Bundle();result.putString("error",error.toString());finish(1,result); }
    }
}
