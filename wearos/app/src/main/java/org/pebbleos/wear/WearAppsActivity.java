package org.pebbleos.wear;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import org.pebbleos.bridge.ui.Ui;
import java.text.Collator;
import java.util.ArrayList;

/** Lists the Wear OS activities the user can launch on this watch. */
public final class WearAppsActivity extends Activity {
    private record App(ComponentName component, CharSequence label, ResolveInfo activity) {}
    private ListView list;

    private static Intent launcherIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        var manager = getPackageManager();
        var apps = new ArrayList<App>();
        for (var activity : manager.queryIntentActivities(launcherIntent(), 0)) {
            var info = activity.activityInfo;
            if (!info.exported || getPackageName().equals(info.packageName)) continue;
            if (info.permission != null && checkSelfPermission(info.permission) != PackageManager.PERMISSION_GRANTED) continue;
            apps.add(new App(new ComponentName(info.packageName, info.name), activity.loadLabel(manager), activity));
        }
        var collator = Collator.getInstance(getResources().getConfiguration().getLocales().get(0));
        apps.sort((a, b) -> collator.compare(a.label().toString(), b.label().toString()));

        list = new ListView(this);
        list.setBackgroundColor(android.graphics.Color.BLACK);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 24), Ui.dp(this, 30));
        var title = Ui.title(this, getString(R.string.wear_apps), 18);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 14));
        list.addHeaderView(title, null, false);
        if (apps.isEmpty()) {
            var empty = Ui.text(this, getString(R.string.wear_apps_empty), 14, Ui.MUTED);
            empty.setGravity(Gravity.CENTER);
            list.addHeaderView(empty, null, false);
        }
        list.setAdapter(new ArrayAdapter<App>(this, 0, apps) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                var row = convertView instanceof AppRow recycled ? recycled : new AppRow();
                var app = getItem(position);
                row.icon.setImageDrawable(app.activity().loadIcon(manager));
                row.label.setText(app.label());
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, position, id) -> {
            if (parent.getItemAtPosition(position) instanceof App app) openApp(app);
        });
        setContentView(list);
        list.requestFocus();
    }

    private void openApp(App app) {
        try {
            startActivity(launcherIntent().setComponent(app.component())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            finish();
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, R.string.wear_app_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_SCROLL && event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            int pixels = Math.round(-event.getAxisValue(MotionEvent.AXIS_SCROLL)
                    * android.view.ViewConfiguration.get(this).getScaledVerticalScrollFactor());
            list.scrollListBy(pixels);
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    private final class AppRow extends LinearLayout {
        private final ImageView icon;
        private final TextView label;

        private AppRow() {
            super(WearAppsActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            int inset = Ui.dp(getContext(), 12);
            setPadding(inset, 0, inset, 0);
            setMinimumHeight(Ui.dp(getContext(), 48));
            icon = new ImageView(getContext());
            int size = Ui.dp(getContext(), 28);
            addView(icon, new LayoutParams(size, size));
            label = Ui.text(getContext(), "", 15, Ui.TEXT);
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            var textLayout = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
            textLayout.setMarginStart(inset);
            addView(label, textLayout);
        }
    }
}
