package org.pebbleos.phone;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import org.pebbleos.bridge.ui.Ui;

public final class HealthRationaleActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(getColor(PhoneUi.PAPER));
        setContentView(root);
        Ui.insets(this, root);
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = Ui.column(this);
        int padding = PhoneUi.dp(this, 20);
        body.setPadding(padding, padding, padding, padding);
        scroll.addView(body);
        root.addView(scroll);

        PhoneUi.add(body, PhoneUi.title(this, "Health data & privacy", 32, PhoneUi.INK), 14);
        PhoneUi.add(body, PhoneUi.row(this, "What Pebble reads",
            "Sleep, walking and running workouts, steps, distance, calories, and heart rate come from the health app you choose.", null), 8);
        PhoneUi.add(body, PhoneUi.row(this, "Where it goes",
            "Pebble Wear reads Health Connect and sends a copy to your watch. It skips data written by the official Pebble app.", null), 8);
        PhoneUi.add(body, PhoneUi.row(this, "Who records it",
            "Wear OS and your health provider record the measurements. Pebble uses the records they make available.", null), 8);
        PhoneUi.add(body, PhoneUi.row(this, "Manage access and history",
            "Change access in Health Connect. In the phone app’s Health tab, you can clear imported history or the watch’s health cache.", null), 14);
        PhoneUi.add(body, PhoneUi.button(this, "Done", PhoneUi.FOREST, PhoneUi.ON_PRIMARY, 0, this::finish), 0);
    }
}
