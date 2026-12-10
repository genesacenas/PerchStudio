package com.bainamigo.perch;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Prefs {
    // Default dock entries: the AI apps, if installed.
    static final String[] AI = {
            "com.facebook.aura",
            "com.openai.chatgpt",
            "com.anthropic.claude",
            "com.google.android.apps.bard"
    };

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("perch", Context.MODE_PRIVATE);
    }

    /** Packages shown in the dock. "-" means the user chose none. */
    static List<String> dock(Context c) {
        String s = sp(c).getString("dock_apps", null);
        List<String> l = new ArrayList<>();
        if (s == null) {
            PackageManager pm = c.getPackageManager();
            for (String p : AI) if (pm.getLaunchIntentForPackage(p) != null) l.add(p);
        } else if (!s.isEmpty() && !s.equals("-")) {
            l.addAll(Arrays.asList(s.split(",")));
        }
        return l;
    }

    private Prefs() {}
}
