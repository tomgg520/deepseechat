package com.deepchat.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 对话本地缓存：退出后还能接着聊。按字符量裁剪，避免文件越滚越大。 */
public final class ChatStore {

    private static final String FILE = "chat.json";
    private static final int MAX_MSGS = 120;
    private static final int MAX_CHARS = 300_000;

    private ChatStore() {
    }

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), FILE);
    }

    public static void save(Context c, List<Msg> list) {
        try {
            JSONArray arr = new JSONArray();
            int from = Math.max(0, list.size() - MAX_MSGS);
            for (int i = from; i < list.size(); i++) {
                Msg m = list.get(i);
                if (m.type == Msg.ERROR) continue;
                if (m.text == null || m.text.isEmpty()) continue;
                JSONObject o = new JSONObject();
                o.put("t", m.type);
                o.put("c", m.text);
                if (m.reasoning != null && !m.reasoning.isEmpty()) o.put("r", m.reasoning);
                if (m.serverToolCalls != null && !m.serverToolCalls.isEmpty()) o.put("s", m.serverToolCalls);
                if (m.sources != null && !m.sources.isEmpty()) o.put("src", m.sources);
                arr.put(o);
            }
            String json = arr.toString();
            if (json.length() > MAX_CHARS) {
                // 太大就只留后半段
                while (arr.length() > 2 && arr.toString().length() > MAX_CHARS) {
                    arr.remove(0);
                }
                json = arr.toString();
            }
            FileOutputStream fos = new FileOutputStream(file(c));
            OutputStreamWriter w = new OutputStreamWriter(fos, StandardCharsets.UTF_8);
            w.write(json);
            w.close();
        } catch (Throwable ignored) {
            // 缓存失败不影响聊天
        }
    }

    public static ArrayList<Msg> load(Context c) {
        ArrayList<Msg> out = new ArrayList<>();
        File f = file(c);
        if (!f.exists()) return out;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONArray arr = new JSONArray(new String(bo.toByteArray(), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                int t = o.optInt("t", Msg.AI);
                if (t != Msg.USER && t != Msg.AI) continue;
                Msg m = new Msg();
                m.type = t;
                m.text = o.optString("c", "");
                m.reasoning = o.optString("r", "");
                m.serverToolCalls = o.optString("s", "");
                m.sources = o.optString("src", "");
                out.add(m);
            }
        } catch (Throwable ignored) {
            out.clear();
        }
        return out;
    }

    public static void clear(Context c) {
        try {
            File f = file(c);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {
        }
    }
}
