package com.kikont.tvmanager.tv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

public class TvUiHelper {

    public static Button createTvButton(Context ctx, String text, String normalHex, String textHex) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextColor(Color.parseColor(textHex));
        b.setAllCaps(false);
        b.setPadding(22, 12, 22, 12);
        applyTvFocusStyle(b, normalHex, "#0EA5E9", "#FACC15", 14f);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(6, 6, 6, 6);
        b.setLayoutParams(lp);
        return b;
    }

    public static void applyTvFocusStyle(View view, String normalHex, String focusFillHex,
                                         String focusBorderHex, float radius) {
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);

        GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor(normalHex));
        normalBg.setCornerRadius(radius);
        normalBg.setStroke(2, Color.parseColor("#334155"));

        GradientDrawable focusedBg = new GradientDrawable();
        focusedBg.setColor(Color.parseColor(focusFillHex));
        focusedBg.setCornerRadius(radius);
        focusedBg.setStroke(5, Color.parseColor(focusBorderHex));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focusedBg);
        states.addState(new int[]{android.R.attr.state_selected}, focusedBg);
        states.addState(new int[]{android.R.attr.state_pressed}, focusedBg);
        states.addState(new int[]{}, normalBg);
        view.setBackground(states);

        view.setOnFocusChangeListener((v, hasFocus) -> {
            v.setScaleX(hasFocus ? 1.05f : 1.0f);
            v.setScaleY(hasFocus ? 1.05f : 1.0f);
        });
    }

    public static void styleTvEditText(EditText et) {
        et.setSingleLine(true);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setFocusable(true);
        et.setFocusableInTouchMode(true);
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.parseColor("#94A3B8"));
        et.setPadding(16, 14, 16, 14);

        GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor("#1E293B"));
        normalBg.setCornerRadius(12f);
        normalBg.setStroke(2, Color.parseColor("#334155"));

        GradientDrawable focusedBg = new GradientDrawable();
        focusedBg.setColor(Color.parseColor("#0F172A"));
        focusedBg.setCornerRadius(12f);
        focusedBg.setStroke(4, Color.parseColor("#FACC15"));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focusedBg);
        states.addState(new int[]{}, normalBg);
        et.setBackground(states);
    }

    public static void styleTvCheckBox(CheckBox cb) {
        cb.setFocusable(true);
        cb.setFocusableInTouchMode(false);
        cb.setTextColor(Color.WHITE);
        cb.setPadding(14, 12, 14, 12);
        applyTvFocusStyle(cb, "#1E293B", "#334155", "#FACC15", 10f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 6, 0, 6);
        cb.setLayoutParams(lp);
    }

    public static void prepareTvScrollView(ScrollView sv) {
        sv.setFocusable(false);
        sv.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
    }
}
