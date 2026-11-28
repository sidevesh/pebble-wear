package org.pebbleos.phone;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import org.pebbleos.bridge.ui.Ui;

public final class HealthRationaleActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root=Ui.column(this);root.setBackgroundColor(Ui.BG);setContentView(root);Ui.insets(this,root);
        ScrollView scroll=new ScrollView(this);LinearLayout body=Ui.column(this);int p=Ui.dp(this,24);body.setPadding(p,p,p,p);scroll.addView(body);root.addView(scroll);
        Ui.add(body,Ui.label(this,"YOUR HEALTH, YOUR CONTROL"));
        Ui.add(body,Ui.title(this,"One source.\nOnly measured data.",30));
        Ui.add(body,Ui.row(this,"What is read","The selected Health Connect provider’s sleep stages, walking/running workouts, daily steps, distance and energy, and historical heart rate.",null));
        Ui.add(body,Ui.row(this,"Where it goes","Derived totals and measured history are transferred privately to your paired Wear OS watch for Pebble apps. This bridge does not upload health data to a server.",null));
        Ui.add(body,Ui.row(this,"No second tracker","Android and your health provider do the recording. The bridge does not run another tracking algorithm. Missing measurements stay unavailable; deep sleep is not relabelled Pebble restful sleep.",null));
        Ui.add(body,Ui.row(this,"Revoke or clear","Revoke access in Health Connect. Clear imported history on the phone or use Clear health cache on the watch to remove local observations. Background health sync is optional and needs a separate grant.",null));
        Ui.add(body,Ui.button(this,"Done",true,this::finish));
    }
}
