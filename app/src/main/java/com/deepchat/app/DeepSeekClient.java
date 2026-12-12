package com.deepchat.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * DeepSeek Chat Completions 的流式客户端。
 * 只依赖 HttpURLConnection + org.json，没有任何第三方库。
 * 所有回调都在后台线程触发，调用方自己切回主线程。
 */
public final class DeepSeekClient {

    public interface Listener {
        /** 深度思考增量 */
        void onReasoning(String delta);

        /** 回答正文增量 */
        void onContent(String delta);

        /** 过程中的状态提示，例如「正在联网搜索…」 */
        void onStatus(String status);

        /** 正常结束；serverToolCalls 为 JSON 数组字符串（可能为空），notes 为已排版好的来源 */
        void onDone(String finishReason, String serverToolCalls, String notes);

        /** 失败，message 已转成中文可读文案 */
        void onError(String message);
    }

    private static final int CONNECT_TIMEOUT = 20_000;
    private static final int READ_TIMEOUT = 180_000;
    private static final int MAX_TOKENS = 16_384;
    private static final int MAX_HISTORY_MSGS = 60;
    private static final int MAX_HISTORY_CHARS = 120_000;
    private static final int MAX_SOURCES = 8;

    private final String baseUrl;
    private final String key;
    private final String model;
    private final String systemPrompt;
    private final boolean search;
    private final boolean thinking;
    private final List<Msg> history;

    private volatile boolean cancelled;
    private volatile HttpURLConnection conn;

    public DeepSeekClient(String baseUrl, String key, String model, String systemPrompt,
                          boolean search, boolean thinking, List<Msg> history) {
        this.baseUrl = baseUrl;
        this.key = key;
        this.model = model;
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        this.search = search;
        this.thinking = thinking;
        this.history = history;
    }

    public void start(final Listener listener) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                execute(listener);
            }
        }, "deepseek-stream");
        t.setDaemon(true);
        t.start();
    }

    public void cancel() {
        cancelled = true;
        HttpURLConnection c = conn;
        if (c != null) {
            try {
                c.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean isCancelled() {
        return cancelled;
    }

    // ------------------------------------------------------------------ 请求

    private JSONObject buildBody() throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("stream", true);
        body.put("max_tokens", MAX_TOKENS);

        JSONObject th = new JSONObject();
        th.put("type", thinking ? "enabled" : "disabled");
        body.put("thinking", th);

        JSONArray messages = new JSONArray();
        if (!systemPrompt.trim().isEmpty()) {
            JSONObject sys = new JSONObject();
            sys.put("role", "system");
            sys.put("content", systemPrompt.trim());
            messages.put(sys);
        }

        int from = pickStart();
        for (int i = from; i < history.size(); i++) {
            Msg m = history.get(i);
            if (m.type == Msg.ERROR) continue;
            if (m.text == null || m.text.isEmpty()) continue;
            if (m.type == Msg.USER) {
                JSONObject o = new JSONObject();
                o.put("role", "user");
                o.put("content", m.text);
                messages.put(o);
            } else {
                JSONObject o = new JSONObject();
                o.put("role", "assistant");
                o.put("content", m.text);
                // 联网模式下这两项必须原样回传，否则服务端会拒绝多轮请求
                if (search || (m.reasoning != null && !m.reasoning.isEmpty())) {
                    o.put("reasoning_content", m.reasoning == null ? "" : m.reasoning);
                }
                if (search && m.serverToolCalls != null && !m.serverToolCalls.isEmpty()) {
                    try {
                        o.put("server_tool_calls", new JSONArray(m.serverToolCalls));
                    } catch (JSONException ignored) {
                    }
                }
                messages.put(o);
            }
        }
        body.put("messages", messages);

        if (search) {
            JSONArray tools = new JSONArray();
            JSONObject t1 = new JSONObject();
            t1.put("type", "deepseek_web_search");
            tools.put(t1);
            JSONObject t2 = new JSONObject();
            t2.put("type", "deepseek_read_url");
            tools.put(t2);
            body.put("tools", tools);
        }
        return body;
    }

    /** 按条数和总字符数从尾部截取历史，老手机上避免请求体过大 */
    private int pickStart() {
        int start = Math.max(0, history.size() - MAX_HISTORY_MSGS);
        int chars = 0;
        for (int i = history.size() - 1; i >= start; i--) {
            Msg m = history.get(i);
            chars += (m.text == null ? 0 : m.text.length())
                    + (m.reasoning == null ? 0 : m.reasoning.length());
            if (chars > MAX_HISTORY_CHARS) {
                start = i;
                break;
            }
        }
        // 保证第一条是 user，避免以 assistant 开头
        while (start < history.size() && history.get(start).type != Msg.USER) start++;
        return Math.min(start, Math.max(0, history.size() - 1));
    }

    // ------------------------------------------------------------------ 执行

    private void execute(Listener l) {
        HttpURLConnection c = null;
        try {
            JSONObject body = buildBody();
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(baseUrl + "/chat/completions");
            c = (HttpURLConnection) url.openConnection();
            conn = c;
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setUseCaches(false);
            c.setConnectTimeout(CONNECT_TIMEOUT);
            c.setReadTimeout(READ_TIMEOUT);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setFixedLengthStreamingMode(payload.length);

            OutputStream os = c.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = c.getResponseCode();
            if (cancelled) return;

            if (code != HttpURLConnection.HTTP_OK) {
                String raw = readAll(c.getErrorStream());
                l.onError(friendly(code, extractMessage(raw)));
                return;
            }

            readStream(c.getInputStream(), l);
        } catch (SocketTimeoutException e) {
            if (!cancelled) l.onError("响应超时。网络慢时可以先关闭「深度思考」再试。");
        } catch (UnknownHostException e) {
            if (!cancelled) l.onError("无法连接 api.deepseek.com，请检查手机网络或代理设置。");
        } catch (IOException e) {
            if (!cancelled) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (msg.contains("Canceled") || msg.contains("closed")) return;
                l.onError("网络错误：" + msg + "\n请检查网络后重试。");
            }
        } catch (Throwable t) {
            if (!cancelled) l.onError("出错了：" + t);
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
            conn = null;
        }
    }

    private void readStream(InputStream is, Listener l) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8), 8192);
        String finish = "";
        String stc = "";
        JSONArray notes = new JSONArray();
        Set<String> seen = new HashSet<>();

        String line;
        while ((line = br.readLine()) != null) {
            if (cancelled) return;
            if (line.isEmpty() || line.charAt(0) == ':') continue;   // keep-alive 注释
            if (line.length() < 6 || !line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.isEmpty()) continue;
            if ("[DONE]".equals(data)) break;

            JSONObject o;
            try {
                o = new JSONObject(data);
            } catch (JSONException bad) {
                continue;
            }

            if (o.has("error")) {
                JSONObject e = o.optJSONObject("error");
                String msg = e == null ? o.optString("error", "") : e.optString("message", "");
                l.onError("生成中断：" + (msg.isEmpty() ? "服务端返回了错误" : msg));
                return;
            }

            JSONArray choices = o.optJSONArray("choices");
            if (choices == null || choices.length() == 0) continue;
            JSONObject ch = choices.optJSONObject(0);
            if (ch == null) continue;

            JSONObject ev = ch.optJSONObject("server_tool_event");
            if (ev != null) {
                String st = statusOf(ev);
                if (st != null) l.onStatus(st);
            }

            JSONObject d = ch.optJSONObject("delta");
            if (d != null) {
                String rc = optText(d, "reasoning_content");
                if (!rc.isEmpty()) l.onReasoning(rc);
                String ct = optText(d, "content");
                if (!ct.isEmpty()) l.onContent(ct);

                JSONArray st = d.optJSONArray("server_tool_calls");
                if (st != null && st.length() > 0) stc = st.toString();

                JSONArray an = d.optJSONArray("annotations");
                if (an != null) {
                    for (int k = 0; k < an.length(); k++) {
                        JSONObject n = an.optJSONObject(k);
                        String url = n == null ? "" : n.optString("url", "");
                        if (n == null || url.isEmpty() || !seen.add(url)) continue;
                        notes.put(n);
                    }
                }
            }

            String fr = ch.optString("finish_reason", "");
            if (!fr.isEmpty() && !"null".equals(fr)) {
                finish = fr;
                break;
            }
        }

        if (cancelled) return;
        l.onDone(finish, stc, buildNotes(notes));
    }

    private static String optText(JSONObject o, String name) {
        if (!o.has(name) || o.isNull(name)) return "";
        String v = o.optString(name, "");
        return "null".equals(v) ? "" : v;
    }

    private static String statusOf(JSONObject ev) {
        String type = ev.optString("type", "");
        if ("step_reasoning_done".equals(type)) return "思考完成，正在整理答案…";

        String action = "";
        JSONObject call = ev.optJSONObject("call");
        if (call != null) {
            JSONObject a = call.optJSONObject("action");
            if (a != null) action = a.optString("type", "");
        }

        if ("call_started".equals(type)) {
            if ("search".equals(action)) return "正在联网搜索…";
            if ("open_page".equals(action)) return "正在打开网页…";
            if ("read_link".equals(action)) return "正在读取链接…";
            if ("find_in_page".equals(action)) return "正在页内查找…";
            return "正在调用联网工具…";
        }
        if ("call_completed".equals(type)) {
            String st = ev.optString("status", "");
            if (st.isEmpty() || "ok".equals(st) || "success".equals(st)) return "已获取网页内容…";
            return "联网操作未成功，继续回答…";
        }
        return null;
    }

    private static String buildNotes(JSONArray notes) {
        if (notes == null || notes.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("参考来源");
        int n = 0;
        for (int i = 0; i < notes.length() && n < MAX_SOURCES; i++) {
            JSONObject o = notes.optJSONObject(i);
            if (o == null) continue;
            String url = o.optString("url", "");
            if (url.isEmpty()) continue;
            String title = o.optString("title", "");
            n++;
            sb.append('\n').append('[').append(n).append("] ");
            sb.append(title.isEmpty() ? url : title);
            if (!title.isEmpty()) sb.append('\n').append(url);
        }
        return n == 0 ? "" : sb.toString();
    }

    // ------------------------------------------------------------------ 连通性测试

    /**
     * 设置页的「测试连接」：发一个最小的非流式请求。
     * 返回 null 表示成功，否则返回可读的错误原因。必须在后台线程调用。
     */
    public static String ping(String baseUrl, String key, String model) {
        HttpURLConnection c = null;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("stream", false);
            body.put("max_tokens", 1);
            JSONObject th = new JSONObject();
            th.put("type", "disabled");
            body.put("thinking", th);
            JSONArray messages = new JSONArray();
            JSONObject u = new JSONObject();
            u.put("role", "user");
            u.put("content", "hi");
            messages.put(u);
            body.put("messages", messages);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            URL url = new URL(baseUrl + "/chat/completions");
            c = (HttpURLConnection) url.openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setUseCaches(false);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setFixedLengthStreamingMode(payload.length);
            OutputStream os = c.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = c.getResponseCode();
            if (code == HttpURLConnection.HTTP_OK) {
                readAll(c.getInputStream());
                return null;
            }
            return friendly(code, extractMessage(readAll(c.getErrorStream())));
        } catch (SocketTimeoutException e) {
            return "连接超时，请检查网络。";
        } catch (UnknownHostException e) {
            return "无法解析 api.deepseek.com，请检查网络。";
        } catch (Throwable t) {
            String m = t.getMessage();
            return "连接失败：" + (m == null ? t.getClass().getSimpleName() : m);
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ------------------------------------------------------------------ 错误

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 32_000) break;
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String extractMessage(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        try {
            JSONObject o = new JSONObject(raw);
            JSONObject e = o.optJSONObject("error");
            if (e != null) {
                String m = e.optString("message", "");
                if (!m.isEmpty()) return m;
            }
            String m = o.optString("message", "");
            if (!m.isEmpty()) return m;
        } catch (Throwable ignored) {
        }
        String t = raw.trim();
        if (t.length() > 240) t = t.substring(0, 240) + "…";
        return t;
    }

    public static String friendly(int code, String message) {
        String m = message == null ? "" : message;
        if (code == 400) return "请求被拒绝了（400）。" + (m.isEmpty() ? "可能是参数或模型名不对。" : m);
        if (code == 401) return "API Key 无效或已过期（401）。请到「设置」里重新填写。";
        if (code == 402) return "账户余额不足（402），请到 DeepSeek 开放平台充值。";
        if (code == 403) return "没有访问权限（403）。" + m;
        if (code == 404) return "接口地址不存在（404）。请检查「设置」里的接口地址。";
        if (code == 422) return "参数不合法（422）。" + m;
        if (code == 429) return "请求太频繁（429），稍等几秒再试。";
        if (code >= 500) return "DeepSeek 服务端出错了（" + code + "），稍后重试即可。";
        if (code > 0) return "请求失败（" + code + "）。" + m;
        return m.isEmpty() ? "请求失败，请检查网络。" : m;
    }
}
