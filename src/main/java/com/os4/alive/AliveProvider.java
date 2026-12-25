// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 Lewewe (HyperMusicCover-Enhanced, https://github.com/Lewewe/HyperMusicCover-Enhanced)
package com.os4.alive;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.service.media.MediaBrowserService;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** Settings and schema for the alive-lyrics extension; the host controls them over this bridge. */
public final class AliveProvider extends ContentProvider {
    public static final Uri URI = Uri.parse("content://com.puhboo.hyperstanza.bridge");
    private static final String[] HOSTS = {
            "com.yzc26623.HyperMusicCoverEnhanced", "top.yzc26623.HMCEnhanced"
    };
    private SharedPreferences prefs;

    @Override public boolean onCreate() {
        prefs = getContext().getSharedPreferences("alive", 0);
        return true;
    }

    private boolean caller(String target) {
        String[] names = getContext().getPackageManager().getPackagesForUid(Binder.getCallingUid());
        if (names != null) for (String name : names) if (target.equals(name)) return true;
        return false;
    }

    private boolean host() {
        for (String host : HOSTS) {
            if (caller(host)) return true;
        }
        return false;
    }

    private int mode() {
        return Math.max(0, Math.min(AliveLyricsEffects.DOODLE, prefs.getInt("mode", 0)));
    }

    private Bundle state() {
        Bundle out = new Bundle();
        out.putBoolean("installed", true);
        out.putBoolean("enabled", mode() > 0);
        out.putString("version", BuildConfig.VERSION_NAME);
        out.putInt("mode", mode());
        out.putInt("aliveFx", mode());
        out.putBoolean("companion", prefs.getBoolean("companion", false));
        out.putStringArrayList("companionPlayers",
                new ArrayList<>(prefs.getStringSet("companionPlayers", Collections.emptySet())));
        out.putBoolean("hostBlocked", prefs.getBoolean("hostBlocked", false));
        out.putBoolean("setupReady", true);
        out.putBoolean("hookActive", true);
        out.putBoolean("frameworkConnected", true);
        out.putString("scopeState", "ready");
        out.putLong("setupStartedAt", 0L);
        out.putInt("setupVersion", BuildConfig.VERSION_CODE);
        return out;
    }

    /** Media browser/session services a player can expose to be listed in the companion menu. */
    private static final String[] PLAYER_ACTIONS = {
            MediaBrowserService.SERVICE_INTERFACE,
            "androidx.media3.session.MediaSessionService",
            "androidx.media3.session.MediaLibraryService"
    };

    /** Installed packages that expose a standard media-session browser service. */
    private void players(Context c, ArrayList<String> labels, ArrayList<String> packages) {
        LinkedHashMap<String, String> found = new LinkedHashMap<>();
        PackageManager pm = c.getPackageManager();
        for (String action : PLAYER_ACTIONS) {
            try {
                Intent query = new Intent(action);
                List<ResolveInfo> services = pm.queryIntentServices(query, PackageManager.MATCH_ALL);
                for (ResolveInfo info : services) {
                    if (info.serviceInfo == null || info.serviceInfo.packageName == null) continue;
                    String packageName = info.serviceInfo.packageName;
                    CharSequence label = info.loadLabel(pm);
                    found.put(packageName, label == null ? packageName : label.toString());
                }
            } catch (Throwable ignored) {
            }
        }
        for (String packageName : found.keySet()) {
            packages.add(packageName);
            labels.add(found.get(packageName));
        }
    }

    private Bundle schema(Bundle data) {
        Context c = getContext();
        // The HMC-E settings language can differ from the device language.
        String tag = data == null ? null : data.getString("locale");
        if (tag != null && !tag.isEmpty()) {
            Locale locale = Locale.forLanguageTag(tag);
            if (!locale.getLanguage().isEmpty()) {
                Configuration config = new Configuration(c.getResources().getConfiguration());
                config.setLocale(locale);
                c = c.createConfigurationContext(config);
            }
        }
        ArrayList<String> choices = new ArrayList<>();
        choices.add(c.getString(R.string.schema_mode_off));
        choices.add(c.getString(R.string.schema_mode_subtle));
        choices.add(c.getString(R.string.schema_mode_dramatic));
        choices.add(c.getString(R.string.schema_mode_eye_candy));
        choices.add(c.getString(R.string.schema_mode_metaphor));
        choices.add(c.getString(R.string.schema_mode_cutout));
        choices.add(c.getString(R.string.schema_mode_poster));
        choices.add(c.getString(R.string.schema_mode_doodle));

        Bundle choice = new Bundle();
        choice.putString("type", "choice");
        choice.putString("key", "mode");
        choice.putString("title", c.getString(R.string.schema_mode));
        choice.putString("summary", c.getString(R.string.schema_mode_summary));
        choice.putStringArrayList("choices", choices);

        ArrayList<Bundle> items = new ArrayList<>();
        items.add(choice);
        Bundle group = new Bundle();
        group.putString("title", c.getString(R.string.schema_group));
        group.putParcelableArrayList("items", items);

        Bundle companionSwitch = new Bundle();
        companionSwitch.putString("type", "switch");
        companionSwitch.putString("key", "companion");
        companionSwitch.putString("title", c.getString(R.string.schema_companion));
        companionSwitch.putString("summary", c.getString(R.string.schema_companion_summary));
        ArrayList<Bundle> companionItems = new ArrayList<>();
        companionItems.add(companionSwitch);

        ArrayList<String> labels = new ArrayList<>();
        ArrayList<String> packages = new ArrayList<>();
        players(c, labels, packages);
        if (!packages.isEmpty()) {
            Bundle item = new Bundle();
            item.putString("type", "multi");
            item.putString("key", "companionPlayers");
            item.putString("title", c.getString(R.string.schema_companion_players));
            item.putString("summary", c.getString(R.string.schema_companion_players_summary));
            item.putStringArrayList("choices", labels);
            item.putStringArrayList("values", packages);
            item.putString("all", c.getString(R.string.schema_companion_players_all));
            item.putString("empty", c.getString(R.string.schema_companion_players_empty));
            item.putString("done", c.getString(R.string.schema_companion_players_done));
            item.putStringArray("requires", new String[]{"companion"});
            companionItems.add(item);
        }
        Bundle companionGroup = new Bundle();
        companionGroup.putString("title", c.getString(R.string.schema_companion_group));
        companionGroup.putParcelableArrayList("items", companionItems);

        ArrayList<Bundle> groups = new ArrayList<>();
        groups.add(group);
        groups.add(companionGroup);
        Bundle out = new Bundle();
        out.putParcelableArrayList("groups", groups);
        return out;
    }

    @Override public synchronized Bundle call(String method, String arg, Bundle data) {
        int uid = Binder.getCallingUid();
        boolean own = uid == Process.myUid();
        boolean wake = "wake".equals(method) && (uid == 0 || uid == Process.SHELL_UID);
        boolean host = host();
        // SystemUI runs the companion inside the loaded extension, so it may read the state.
        boolean system = uid == Process.SYSTEM_UID || caller("com.android.systemui");
        if (!own && !host && !wake && !system) throw new SecurityException("Untrusted HyperStanza bridge caller");
        if ("schema".equals(method)) {
            if (!host && !own) throw new SecurityException("Only the host can read the settings page");
            return schema(data);
        } else if ("configure".equals(method)) {
            if (!host && !own) throw new SecurityException("Only the host can configure HyperStanza");
            if (data != null) {
                SharedPreferences.Editor edit = prefs.edit();
                boolean changed = false;
                if (data.containsKey("mode")) {
                    edit.putInt("mode", Math.max(0, Math.min(AliveLyricsEffects.DOODLE, data.getInt("mode"))));
                    changed = true;
                }
                if (data.containsKey("hostBlocked")) {
                    edit.putBoolean("hostBlocked", data.getBoolean("hostBlocked"));
                    changed = true;
                }
                if (data.containsKey("companion")) {
                    edit.putBoolean("companion", data.getBoolean("companion"));
                    changed = true;
                }
                if (data.containsKey("companionPlayers")) {
                    ArrayList<String> list = data.getStringArrayList("companionPlayers");
                    edit.putStringSet("companionPlayers",
                            list == null ? new HashSet<>() : new HashSet<>(list));
                    changed = true;
                }
                if (changed) edit.apply();
            }
            getContext().getContentResolver().notifyChange(URI, null);
            return state();
        } else if ("block".equals(method)) {
            if (!host && !own) throw new SecurityException("Only the host can block HyperStanza");
            if (data != null) {
                prefs.edit().putBoolean("hostBlocked", data.getBoolean("hostBlocked")).apply();
            }
            getContext().getContentResolver().notifyChange(URI, null);
            return state();
        } else if ("query".equals(method) || "wake".equals(method)
                || "requestScopes".equals(method) || "prepareRestart".equals(method)) {
            return state();
        }
        return new Bundle();
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
