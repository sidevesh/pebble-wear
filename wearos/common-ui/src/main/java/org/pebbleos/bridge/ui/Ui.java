package org.pebbleos.bridge.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Small native-view design system; no animation loop or dependency on the firmware. */
public final class Ui {
    public static final int BG=Color.rgb(12,17,19), SURFACE=Color.rgb(26,35,38),
        TEXT=Color.rgb(241,247,244), MUTED=Color.rgb(165,183,178),
        ACCENT=Color.rgb(187,247,208), LILAC=Color.rgb(202,190,255);
    private Ui() {}
    public static int dp(Context c,float n) { return Math.round(c.getResources().getDisplayMetrics().density*n); }
    public static GradientDrawable shape(int color,int radius,Context c) {
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;
    }
    public static TextView text(Context c,String value,int size,int color) {
        TextView t=new TextView(c);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setFontFeatureSettings("kern");t.setIncludeFontPadding(false);return t;
    }
    public static TextView title(Context c,String value,int size) {
        TextView t=text(c,value,size,TEXT);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;
    }
    public static LinearLayout column(Context c) { LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l; }
    public static void gap(LinearLayout l,int height) { View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,dp(l.getContext(),height))); }
    public static LinearLayout card(Context c) {
        LinearLayout l=column(c);l.setPadding(dp(c,20),dp(c,20),dp(c,20),dp(c,20));l.setBackground(shape(SURFACE,26,c));return l;
    }
    public static void add(LinearLayout body,View v) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(body.getContext(),12);body.addView(v,p);
    }
    public static Button button(Context c,String label,boolean primary,Runnable action) {
        Button b=new Button(c);b.setText(label);b.setAllCaps(false);b.setTextSize(15);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setTextColor(primary ? Color.rgb(19,41,30) : TEXT);b.setMinHeight(dp(c,52));b.setMinimumHeight(dp(c,52));
        b.setPadding(dp(c,18),dp(c,14),dp(c,18),dp(c,14));b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),shape(primary ? ACCENT : SURFACE,28,c),null));
        b.setOnClickListener(v->action.run());return b;
    }
    public static View row(Context c,String title,String detail,Runnable action) {
        LinearLayout l=card(c);l.setPadding(dp(c,20),dp(c,17),dp(c,20),dp(c,17));
        TextView name=title(c,title,16);l.addView(name);
        if(detail!=null && !detail.isEmpty()) { gap(l,6);TextView subtitle=text(c,detail,13,MUTED);subtitle.setLineSpacing(dp(c,2),1);l.addView(subtitle); }
        if(action!=null) { l.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF),shape(SURFACE,26,c),null));l.setOnClickListener(v->action.run());l.setFocusable(true); }
        return l;
    }
    public static TextView label(Context c,String value) { TextView t=text(c,value.toUpperCase(java.util.Locale.ROOT),11,ACCENT);t.setLetterSpacing(.12f);return t; }
    public static void insets(Activity a,View root) {
        if(android.os.Build.VERSION.SDK_INT>=30)a.getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v,i)-> { v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i; });
        root.requestApplyInsets();
    }
}
