// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 電子紙友善的畫面元件：白底黑字、大按鈕、沒有動畫。各個設定畫面共用。 */
final class Ui {
    final Activity a;
    final ScrollView scroll;
    final LinearLayout root;

    /** 建立一頁直向捲動的畫面；加完元件後呼叫 show()。 */
    Ui(Activity a) {
        this.a = a;
        a.getWindow().setWindowAnimations(0);
        scroll = new ScrollView(a);
        scroll.setBackgroundColor(Color.WHITE);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        root.setPadding(p, p, p, p);
        scroll.addView(root);
    }

    /** 顯示畫面；重畫同一頁時保留捲動位置。 */
    void show(int scrollY) {
        a.setContentView(scroll);
        if (scrollY > 0) scroll.post(() -> scroll.scrollTo(0, scrollY));
    }

    void title(String s) { root.addView(text(s, 30, true)); }

    void section(String s) {
        TextView t = text(s, 22, true);
        t.setPadding(0, dp(24), 0, dp(6));
        root.addView(t);
    }

    void note(String s) {
        TextView t = text(s, 15, false);
        t.setPadding(0, dp(4), 0, dp(4));
        root.addView(t);
    }

    /** 一整列的按鈕。 */
    Button button(String s, Runnable r) {
        Button b = rawButton(s, r);
        root.addView(b);
        return b;
    }

    /** 橫向一列，搭配 choice() 使用；已加進畫面。 */
    LinearLayout row() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(l);
        return l;
    }

    /** 列裡的一個選項，選中的是黑底白字。 */
    void choice(LinearLayout row, String s, boolean on, Runnable r) {
        Button b = rawButton(s, r);
        if (on) {
            b.setTextColor(Color.WHITE);
            b.setBackground(box(Color.BLACK));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setLayoutParams(lp);
        row.addView(b);
    }

    Button rawButton(String s, Runnable r) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setTextColor(Color.BLACK);
        b.setBackground(box(Color.WHITE));
        b.setStateListAnimator(null);
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setMinHeight(dp(56));
        b.setLayoutParams(lp);
        return b;
    }

    TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(Color.BLACK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    GradientDrawable box(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(2), Color.BLACK);
        d.setCornerRadius(dp(10));
        return d;
    }

    void toast(String s) { Toast.makeText(a, s, Toast.LENGTH_LONG).show(); }

    int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics());
    }
}
