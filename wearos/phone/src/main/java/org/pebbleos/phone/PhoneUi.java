package org.pebbleos.phone;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import org.pebbleos.bridge.ui.Ui;

final class PhoneUi {
    static final int PAPER = R.color.pebble_paper;
    static final int INK = R.color.pebble_ink;
    static final int MUTED = R.color.pebble_muted;
    static final int LINE = R.color.pebble_line;
    static final int SURFACE = R.color.pebble_surface;
    static final int FOREST = R.color.pebble_forest;
    static final int ON_PRIMARY = R.color.pebble_on_primary;
    static final int MINT = R.color.pebble_mint;
    static final int LIME = R.color.pebble_lime;
    static final int HERO = R.color.pebble_hero;
    static final int HERO_DETAIL = R.color.pebble_hero_detail;
    static final int HERO_INK = R.color.pebble_hero_ink;
    static final int ON_LIME = R.color.pebble_on_lime;

    private PhoneUi() {}

    static TextView text(Context context, String value, int size, int color) {
        TextView view = Ui.text(context, value, size, context.getColor(color));
        view.setIncludeFontPadding(true);
        view.setLineSpacing(dp(context, 2), 1f);
        return view;
    }

    static TextView title(Context context, String value, int size, int color) {
        TextView view = text(context, value, size, color);
        view.setTypeface(Typeface.create(size >= 28 ? "sans-serif" : "sans-serif-medium", size >= 28 ? Typeface.BOLD : Typeface.NORMAL));
        if (size >= 28) view.setLetterSpacing(-.035f);
        return view;
    }

    static int dp(Context context, int size) { return Ui.dp(context, size); }

    static GradientDrawable surface(Context context, int fill, int radius, int border) {
        GradientDrawable drawable = Ui.shape(context.getColor(fill), radius, context);
        if (border != 0) drawable.setStroke(dp(context, 1), context.getColor(border));
        return drawable;
    }

    static RippleDrawable tap(Context context, int fill, int radius, int border) {
        return new RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.pebble_ripple)), surface(context, fill, radius, border), null);
    }

    static void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(parent.getContext(), margin);
        parent.addView(view, layout);
    }

    static LinearLayout panel(Context context, int fill, int radius, int padding) {
        LinearLayout panel = Ui.column(context);
        int inset = dp(context, padding);
        panel.setPadding(inset, inset, inset, inset);
        panel.setBackground(surface(context, fill, radius, fill == SURFACE ? LINE : 0));
        return panel;
    }

    static Button button(Context context, String label, int fill, int ink, int border, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(context.getColor(ink));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setStateListAnimator(null);
        button.setBackground(tap(context, fill, 16, border));
        button.setMinimumHeight(dp(context, 52));
        button.setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    static ImageView icon(Context context, int resource, int tint) {
        ImageView view = new ImageView(context);
        view.setImageResource(resource);
        view.setImageTintList(ColorStateList.valueOf(context.getColor(tint)));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    static LinearLayout row(Context context, String name, String detail, Runnable action) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(context, 16);
        row.setPaddingRelative(pad, dp(context, 13), pad, dp(context, 13));
        row.setBackground(action == null ? surface(context, SURFACE, 19, LINE) : tap(context, SURFACE, 19, LINE));
        LinearLayout labels = Ui.column(context);
        labels.addView(title(context, name, 16, INK));
        if (!detail.isEmpty()) labels.addView(text(context, detail, 14, MUTED));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        if (action != null) {
            LinearLayout.LayoutParams arrow = new LinearLayout.LayoutParams(dp(context, 18), dp(context, 18));
            arrow.setMarginStart(dp(context, 12));
            row.addView(icon(context, R.drawable.arrow_next, FOREST), arrow);
            row.setFocusable(true);
            row.setOnClickListener(v -> action.run());
        }
        return row;
    }

    static View toggle(Context context, String name, String detail, boolean checked, Runnable action) {
        LinearLayout row = row(context, name, detail, null);
        row.setBackground(tap(context, SURFACE, 19, LINE));
        row.setOnClickListener(v -> action.run());
        row.setFocusable(true);
        if (Build.VERSION.SDK_INT >= 30) row.setStateDescription(checked ? "On" : "Off");
        Switch indicator = new Switch(context);
        indicator.setChecked(checked);
        indicator.setClickable(false);
        indicator.setFocusable(false);
        indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-2, -2);
        space.setMarginStart(dp(context, 12));
        row.addView(indicator, space);
        return row;
    }

    static View tab(Context context, String label, int resource, boolean selected, Runnable action) {
        LinearLayout tab = Ui.column(context);
        tab.setGravity(Gravity.CENTER);
        tab.setMinimumHeight(dp(context, 57));
        tab.setPadding(0, dp(context, 4), 0, dp(context, 3));
        tab.setBackground(tap(context, PAPER, 16, 0));
        tab.setContentDescription(label);
        tab.setSelected(selected);
        tab.setFocusable(true);
        tab.setOnClickListener(v -> action.run());
        ImageView glyph = icon(context, resource, selected ? FOREST : MUTED);
        glyph.setPadding(dp(context, 20), dp(context, 4), dp(context, 20), dp(context, 4));
        if (selected) glyph.setBackground(surface(context, MINT, 16, 0));
        tab.addView(glyph, new LinearLayout.LayoutParams(dp(context, 61), dp(context, 28)));
        TextView caption = title(context, label, 12, selected ? INK : MUTED);
        caption.setGravity(Gravity.CENTER);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tab.addView(caption, new LinearLayout.LayoutParams(-2, -2));
        return tab;
    }
}
