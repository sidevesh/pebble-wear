package org.pebbleos.wear;

import android.Manifest;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.fragment.app.FragmentActivity;
import org.pebbleos.bridge.ui.Ui;
import java.io.File;
import java.util.Arrays;

/** Host controls never boot firmware merely to display a settings page. */
public final class DashboardActivity extends FragmentActivity {
    private LinearLayout body;
    private ScrollView scroll;
    private String page="home";
    private static final java.util.concurrent.ExecutorService io=java.util.concurrent.Executors.newSingleThreadExecutor();
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        page=state==null ? getIntent().getStringExtra("page") : state.getString("page");if(page==null)page="home";
        getOnBackPressedDispatcher().addCallback(this,new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { if(page.equals("home"))finish();else show("home"); }
        });render();
    }
    @Override protected void onSaveInstanceState(Bundle out) { out.putString("page",page);super.onSaveInstanceState(out); }
    @Override protected void onResume() { super.onResume();if(body!=null)render(); }
    private android.content.SharedPreferences prefs() { return getSharedPreferences("runtime",0); }
    private void show(String next) { page=next;render(); }
    private void render() {
        scroll=new ScrollView(this);scroll.setBackgroundColor(Ui.BG);scroll.setFillViewport(true);scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        body=Ui.column(this);int edge=Ui.dp(this,16);body.setPadding(edge,Ui.dp(this,page.equals("home") ? 30 : 40),edge,Ui.dp(this,64));scroll.addView(body);setContentView(scroll);
        String title=switch(page) {case "apps"->"Apps";case "connection"->"Connect phone";case "health"->"Health";case "power"->"Battery & behavior";case "about"->"About Pebble";case "controls"->"Using Pebble";default->"Pebble Wear";};
        TextView heading=Ui.title(this,title,page.equals("power") ? 23 : 27);heading.setGravity(Gravity.CENTER);Ui.add(body,heading);
        switch(page) { case "apps": apps();break;case "connection": connection();break;case "health": health();break;case "power": power();break;case "about": about();break;case "controls": controls();break;default:home(); }
        if(!page.equals("home"))button("Back to controls",false,()->show("home"));
        scroll.setFocusable(true);scroll.requestFocus();
    }
    private void row(String title,String detail,Runnable action) { Ui.add(body,Ui.row(this,title,detail,action)); }
    private void button(String label,boolean primary,Runnable action) { Ui.add(body,Ui.button(this,label,primary,action)); }
    private void home() {
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.ic_pebble);body.addView(icon,new LinearLayout.LayoutParams(-1,Ui.dp(this,48)));Ui.gap(body,8);
        button("Open Pebble",true,()->startActivity(new Intent(this,MainActivity.class)));
        row("Connect phone",RuntimeService.enabled(this) ? "Phone connection on" : "Add your watch to Pebble",()->show("connection"));
        row("Using Pebble","Learn the on-screen buttons",()->show("controls"));
        row("Apps","Install from a file",()->show("apps"));
        row("Health","Android does the tracking",()->show("health"));
        row("Battery & behavior","Sleep, display and recovery",()->show("power"));
        row("About","Runtime & compatibility",()->show("about"));
    }
    private void controls() {
        row("Move and select","Tap the upper or lower button on the right to move. Tap the middle button to select.",null);
        row("Go back","Tap the button on the left. Inside a touch app, use the center of the screen.",null);
        row("Open these controls","Touch and hold near the top edge of the screen.",null);
        button("Open Pebble",true,()->startActivity(new Intent(this,MainActivity.class)));
    }
    private void apps() {
        button("Install .pbw",true,this::choosePbw);
        row("Your Pebble favorites","Open Pebble to browse installed apps and watchfaces. New .pbw files can also arrive from your phone.",null);
        row("Supported runtimes", BuildConfig.FULL_EMULATION
                ? "Full ARM system emulation. Pebble apps and Moddable XS run together inside the 32-bit firmware."
                : "ARM apps through SAMSA. Alloy through native Moddable XS. Some app features remain limited.",null);
        row("Private, resumable delivery","Transfers verify content before importing and retain interrupted downloads.",null);
    }
    private void connection() {
        boolean enabled=RuntimeService.enabled(this);
        button(enabled ? "Turn phone connection off" : "Turn phone connection on",true,()-> { RuntimeService.enable(this,!enabled);render(); });
        row(enabled ? "Continue on your phone" : "Already paired with Wear OS?",enabled ? "Open Pebble Wear on your phone and follow Set up my watch." : "Pair this watch with your phone first using the app it came with.",null);
        button("Allow notifications",false,()-> { if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},1);else Toast.makeText(this,"Notifications available",Toast.LENGTH_SHORT).show(); });
    }
    private String grant(String permission) { return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED ? "Allowed" : "Not allowed"; }
    private void health() {
        row("No duplicate tracking","Wear OS provides passive activity and heart rate. Your phone imports measured history from one health provider.",null);
        button("Activity · "+grant(Manifest.permission.ACTIVITY_RECOGNITION),true,()->requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION},1));
        String hr=Build.VERSION.SDK_INT>=36 ? "android.permission.health.READ_HEART_RATE" : Manifest.permission.BODY_SENSORS;
        button("Heart rate · "+grant(hr),false,()->requestPermissions(new String[]{hr},1));
        if(Build.VERSION.SDK_INT>=33) {
            String background=Build.VERSION.SDK_INT>=36 ? "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" : "android.permission.BODY_SENSORS_BACKGROUND";
            button("Background heart rate",false,()->requestPermissions(new String[]{background},1));
        }
        row("History from your phone","Choose a provider in the phone app. Missing measurements remain unavailable; sleep stages are not guessed.",null);
        button("Clear health cache",false,()->new AlertDialog.Builder(this).setTitle("Clear watch cache?").setMessage("Remove local health observations. Your provider’s original records are kept.").setNegativeButton("Keep",null).setPositiveButton("Clear",(d,w)-> {
            io.execute(()-> {try(HealthStore store=new HealthStore(this)) {store.clear();}HostServices.changed();runOnUiThread(()->Toast.makeText(this,"Health cache cleared",Toast.LENGTH_SHORT).show());});
        }).show());
    }
    private void power() {
        String mode=prefs().getString("renderMode",RenderPolicy.DEFAULT_MODE);
        row("Display budget",switch(mode) {case "saver"->"Battery saver · up to 10 fps";case "smooth"->"Smooth · up to 60 fps";default->"Balanced · up to 30 fps";},()->new AlertDialog.Builder(this).setTitle("Display budget").setSingleChoiceItems(new String[]{"Battery saver · 10 fps","Balanced · 30 fps","Smooth · 60 fps"},mode.equals("saver")?0:mode.equals("smooth")?2:1,(d,w)-> {
            prefs().edit().putString("renderMode",new String[]{"saver","balanced","smooth"}[w]).apply();RuntimeBridge.INSTANCE.renderPolicyChanged();d.dismiss();render();
        }).show());
        boolean keepRunning=GuestSessionService.keepRunning(this);
        row("Keep running with screen off",keepRunning ? "On · Pebble apps and timers stay active. Uses more battery." : "Off · Pebble can sleep when you leave it. App timers can wait until you return.",()-> {
            prefs().edit().putBoolean("keepRunning",!keepRunning).apply();
            if(keepRunning)GuestSessionService.pause(this);
            render();
        });
        row("When the display dims","Your Pebble face can stay visible in a dim, occasionally refreshed view.",null);
        PowerManager power=getSystemService(PowerManager.class);
        button(power.isIgnoringBatteryOptimizations(getPackageName()) ? "Background battery access · allowed" : "Allow background battery access",false,()-> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName()))); }
            catch(ActivityNotFoundException unavailable) { Toast.makeText(this,"Battery exemption settings are unavailable on this watch",Toast.LENGTH_LONG).show(); }
        });
        row("Pause the session","Freezes the guest without closing its Pebble app. Reopening Pebble resumes execution. User alarms and explicit wakeups can still wake it; paused worker timers use best-effort scheduling.",null);
        button("Pause Pebble session",false,()-> {GuestSessionService.pause(this);render();Toast.makeText(this,"Session paused. Reopen Pebble to resume.",Toast.LENGTH_LONG).show();});
        button("Stop background worker",false,()-> {RuntimeBridge.INSTANCE.stopWorker();Toast.makeText(this,"Worker stop requested",Toast.LENGTH_SHORT).show();});
        String mic=grant(Manifest.permission.RECORD_AUDIO);
        button("Microphone · "+mic,false,()->requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},1));
        button("Precise alarm access",false,()-> {if(Build.VERSION.SDK_INT>=31)startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));});
        button("Restart safely",false,()-> {try {RuntimeBridge.INSTANCE.start(this);RuntimeBridge.INSTANCE.retry();startActivity(new Intent(this,MainActivity.class));}catch(java.io.IOException error){Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show();}});
    }
    private void about() {
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.ic_pebble);body.addView(icon,new LinearLayout.LayoutParams(-1,Ui.dp(this,84)));Ui.gap(body,14);
        row("Pebble Wear " + BuildConfig.VERSION_NAME, BuildConfig.FULL_EMULATION
                ? "Full ARM PebbleOS. Android-owned health, hardware and sleep."
                : "Native PebbleOS and XS with SAMSA app compatibility.",null);
        row("App compatibility", BuildConfig.FULL_EMULATION
                ? "ARM binaries and Alloy run in the guest firmware. Compatibility still depends on supported PBW platforms, available host data, hardware and phone services."
                : "Some PBW platforms, direct guest XS structures and resource-heavy apps remain limited. ARM and Alloy are supported runtime paths, not a promise that every app works.",null);
        row("Watchface behavior","This is a watch app. Wear OS system watchfaces use a separate declarative format. Ambient retains a dim Pebble image with occasional updates.",null);
        row("Health boundaries","No synthetic minute motion, VMC or restful-sleep data. Smart-wake behavior requires live measurements that may be unavailable.",null);
    }
    private void choosePbw() {
        File inbox=new File(getFilesDir(),"inbox");File[] files=inbox.listFiles(f->f.isFile()&&f.getName().endsWith(".pbw"));
        if(files==null)files=new File[0];Arrays.sort(files,java.util.Comparator.comparing(File::getName));
        File[] choices=files;String[] labels=new String[files.length+1];for(int i=0;i<files.length;i++)labels[i]=files[i].getName();labels[files.length]="Browse files…";
        new AlertDialog.Builder(this).setTitle("Install Pebble app").setItems(labels,(d,w)-> {
            if(w<choices.length)install(Uri.fromFile(choices[w]));
            else try {startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),2);}
            catch(ActivityNotFoundException missing){Toast.makeText(this,"Use the phone app to send a .pbw",Toast.LENGTH_LONG).show();}
        }).show();
    }
    private void install(Uri uri) {
        try {RuntimeBridge.INSTANCE.start(this);RuntimeBridge.INSTANCE.lease(15000);}catch(java.io.IOException error){return;}
        io.execute(()-> {
            long deadline=SystemClock.elapsedRealtime()+15000;
            while(!RuntimeBridge.INSTANCE.nativeReady()&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(50);
            if(RuntimeBridge.INSTANCE.nativeReady())RuntimeBridge.INSTANCE.install(this,uri);
            else runOnUiThread(()->Toast.makeText(this,"Firmware not ready. Open Pebble and try again.",Toast.LENGTH_LONG).show());
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {super.onActivityResult(request,result,data);if(request==2&&result==RESULT_OK&&data!=null&&data.getData()!=null)install(data.getData());}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants) {super.onRequestPermissionsResult(request,permissions,grants);RuntimeBridge.INSTANCE.resourcesChanged();HostServices.register(this);render();}
    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if(event.getAction()==MotionEvent.ACTION_SCROLL&&event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {scroll.smoothScrollBy(0,Math.round(-event.getAxisValue(MotionEvent.AXIS_SCROLL)*Ui.dp(this,52)));return true;}return super.onGenericMotionEvent(event);
    }
}
