package com.deepchat.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;

/** 主界面：聊天、模型切换、联网/深度思考开关都在这一页。 */
public final class MainActivity extends Activity implements ChatAdapter.Actions {

    private static final int REFRESH_MS = 70;

    private Prefs prefs;
    private ListView list;
    private ChatAdapter adapter;
    private final ArrayList<Msg> msgs = new ArrayList<>();

    private EditText input;
    private TextView send;
    private TextView modelBtn;
    private TextView chipSearch;
    private TextView chipThinking;
    private TextView hint;
    private View empty;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuffer outBuf = new StringBuffer();
    private final StringBuffer thinkBuf = new StringBuffer();

    private DeepSeekClient client;
    private Msg streamingMsg;
    private boolean refreshScheduled;
    private boolean autoScroll = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);
        bindViews();

        msgs.addAll(ChatStore.load(this));
        adapter = new ChatAdapter(this, msgs, this);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                    autoScroll = false;
                } else if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE && isAtBottom()) {
                    autoScroll = true;
                }
            }

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {
            }
        });

        refreshChrome();
        updateEmpty();
        list.post(new Runnable() {
            @Override
            public void run() {
                scrollToBottom(true);
            }
        });
    }

    private void bindViews() {
        list = (ListView) findViewById(R.id.list);
        input = (EditText) findViewById(R.id.input);
        send = (TextView) findViewById(R.id.send);
        modelBtn = (TextView) findViewById(R.id.model);
        chipSearch = (TextView) findViewById(R.id.chipSearch);
        chipThinking = (TextView) findViewById(R.id.chipThinking);
        hint = (TextView) findViewById(R.id.hint);
        empty = findViewById(R.id.empty);

        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendMessage();
            }
        });
        modelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showModelMenu();
            }
        });
        chipSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setSearch(!prefs.search());
                refreshChrome();
            }
        });
        chipThinking.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setThinking(!prefs.thinking());
                refreshChrome();
            }
        });
        findViewById(R.id.newChat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmNewChat();
            }
        });
        findViewById(R.id.settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings();
            }
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                send.setAlpha(s.toString().trim().isEmpty() ? 0.45f : 1f);
            }
        });
        send.setAlpha(0.45f);
    }

    // ------------------------------------------------------------ 顶栏 / 开关

    private void refreshChrome() {
        boolean pro = Prefs.MODEL_PRO.equals(prefs.modelKey());
        modelBtn.setText(pro ? "4 Pro ▾" : "4.1 Flash ▾");
        styleChip(chipSearch, prefs.search());
        styleChip(chipThinking, prefs.thinking());
        if (prefs.search() && pro) {
            hint.setText("联网建议用 4.1 Flash");
        } else if (!prefs.hasKey()) {
            hint.setText("需要填写 API Key");
        } else {
            hint.setText("");
        }
    }

    private void styleChip(TextView chip, boolean on) {
        chip.setBackgroundResource(on ? R.drawable.bg_pill : R.drawable.bg_input);
        chip.setTextColor(on ? Ui.BRAND : Ui.TEXT_DIM);
        chip.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
    }

    private void showModelMenu() {
        PopupMenu menu = new PopupMenu(this, modelBtn);
        menu.getMenu().add(0, 1, 0, "4.1 Flash  ·  快");
        menu.getMenu().add(0, 2, 1, "4 Pro  ·  强");
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                prefs.setModelKey(item.getItemId() == 2 ? Prefs.MODEL_PRO : Prefs.MODEL_FLASH);
                refreshChrome();
                return true;
            }
        });
        menu.show();
    }

    // ------------------------------------------------------------ 发送

    private void sendMessage() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if (client != null) {
            Ui.toast(this, "正在回答中，请稍候");
            return;
        }
        if (!prefs.hasKey()) {
            Ui.toast(this, "请先在设置里填写 DeepSeek API Key");
            openSettings();
            return;
        }
        input.setText("");
        Msg u = Msg.user(text);
        msgs.add(u);
        Msg a = Msg.ai();
        a.streaming = true;
        a.status = prefs.thinking() ? "正在思考…" : "正在生成…";
        msgs.add(a);
        adapter.notifyDataSetChanged();
        updateEmpty();
        autoScroll = true;
        scrollToBottom(true);
        startRequest(a);
    }

    private void startRequest(final Msg target) {
        outBuf.setLength(0);
        thinkBuf.setLength(0);
        final DeepSeekClient c = new DeepSeekClient(
                prefs.baseUrl(), prefs.key(), prefs.modelId(), prefs.systemPrompt(),
                prefs.search(), prefs.thinking(), msgs);
        client = c;
        streamingMsg = target;
        setSending(true);

        c.start(new DeepSeekClient.Listener() {
            @Override
            public void onReasoning(String delta) {
                if (client != c) return;
                thinkBuf.append(delta);
                scheduleRefresh();
            }

            @Override
            public void onContent(String delta) {
                if (client != c) return;
                outBuf.append(delta);
                scheduleRefresh();
            }

            @Override
            public void onStatus(final String status) {
                if (client != c) return;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (client != c || streamingMsg == null) return;
                        streamingMsg.status = status;
                        adapter.notifyDataSetChanged();
                        scrollToBottom(false);
                    }
                });
            }

            @Override
            public void onDone(final String finish, final String stc, final String notes) {
                if (client != c) return;
                client = null;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        completeRequest(target, finish, stc, notes);
                    }
                });
            }

            @Override
            public void onError(final String message) {
                if (client != c) return;
                client = null;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        failRequest(target, message);
                    }
                });
            }
        });
    }

    private void scheduleRefresh() {
        if (refreshScheduled) return;
        refreshScheduled = true;
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshScheduled = false;
                Msg a = streamingMsg;
                if (a == null || !a.streaming) return;
                a.text = outBuf.toString();
                a.reasoning = thinkBuf.toString();
                adapter.notifyDataSetChanged();
                scrollToBottom(false);
            }
        }, REFRESH_MS);
    }

    private void completeRequest(Msg target, String finish, String stc, String notes) {
        target.text = outBuf.toString();
        target.reasoning = thinkBuf.toString();
        target.serverToolCalls = stc == null ? "" : stc;
        target.sources = notes == null ? "" : notes;
        target.streaming = false;
        target.status = "";
        if ("length".equals(finish)) {
            target.text = target.text + "\n\n（已达到单次输出上限，发送「继续」可以接着写）";
        } else if ("content_filter".equals(finish)) {
            target.text = target.text + "\n\n（内容被安全策略截断）";
        }
        streamingMsg = null;
        setSending(false);

        if (target.text.trim().isEmpty() && target.reasoning.trim().isEmpty()) {
            int idx = msgs.indexOf(target);
            if (idx >= 0) msgs.remove(idx);
            msgs.add(Msg.error("没有收到任何内容，请重试。"));
        }
        adapter.notifyDataSetChanged();
        updateEmpty();
        scrollToBottom(true);
        ChatStore.save(this, msgs);
    }

    private void failRequest(Msg target, String message) {
        target.text = outBuf.toString();
        target.reasoning = thinkBuf.toString();
        target.streaming = false;
        target.status = "";
        streamingMsg = null;
        setSending(false);

        boolean empty = target.text.trim().isEmpty() && target.reasoning.trim().isEmpty();
        int idx = msgs.indexOf(target);
        if (empty && idx >= 0) {
            msgs.set(idx, Msg.error(message));
        } else {
            msgs.add(Msg.error(message));
        }
        adapter.notifyDataSetChanged();
        updateEmpty();
        scrollToBottom(true);
        ChatStore.save(this, msgs);
    }

    private void setSending(boolean sending) {
        send.setAlpha(sending ? 0.45f : (input.getText().toString().trim().isEmpty() ? 0.45f : 1f));
    }

    private void cancelCurrent() {
        if (client != null) {
            DeepSeekClient c = client;
            client = null;
            c.cancel();
        }
        Msg a = streamingMsg;
        if (a != null) {
            a.text = outBuf.toString();
            a.reasoning = thinkBuf.toString();
            a.streaming = false;
            a.status = "";
            if (a.text.trim().isEmpty() && a.reasoning.trim().isEmpty()) {
                int idx = msgs.indexOf(a);
                if (idx >= 0) msgs.remove(idx);
            }
            streamingMsg = null;
            adapter.notifyDataSetChanged();
            ChatStore.save(this, msgs);
        }
        setSending(false);
    }

    // ------------------------------------------------------------ 交互

    private void confirmNewChat() {
        if (msgs.isEmpty() && client == null) {
            Ui.toast(this, "已经是新对话了");
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("清空当前对话？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        cancelCurrent();
                        msgs.clear();
                        ChatStore.clear(MainActivity.this);
                        adapter.notifyDataSetChanged();
                        updateEmpty();
                        streamingMsg = null;
                    }
                })
                .show();
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void updateEmpty() {
        empty.setVisibility(msgs.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private boolean isAtBottom() {
        if (msgs.isEmpty()) return true;
        return list.getLastVisiblePosition() >= msgs.size() - 1;
    }

    private void scrollToBottom(final boolean force) {
        final int count = msgs.size();
        if (count == 0) return;
        if (!force && !autoScroll) return;
        if (force) autoScroll = true;
        list.post(new Runnable() {
            @Override
            public void run() {
                int pos = count - 1;
                if (pos < 0) return;
                if (list.getLastVisiblePosition() != pos) {
                    list.setSelection(pos);
                    return;
                }
                View child = list.getChildAt(list.getChildCount() - 1);
                if (child == null) {
                    list.setSelection(pos);
                    return;
                }
                int offset = list.getHeight() - child.getHeight() - Ui.dp(MainActivity.this, 6);
                list.setSelectionFromTop(pos, offset);
            }
        });
    }

    // ------------------------------------------------------------ 生命周期

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.pendingClear()) {
            prefs.setPendingClear(false);
            cancelCurrent();
            msgs.clear();
            ChatStore.clear(this);
            if (adapter != null) {
                adapter.notifyDataSetChanged();
                updateEmpty();
            }
        }
        refreshChrome();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ChatStore.save(this, msgs);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (client != null) {
            client.cancel();
            client = null;
        }
        ui.removeCallbacksAndMessages(null);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && client != null) {
            cancelCurrent();
            Ui.toast(this, "已停止生成");
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ------------------------------------------------------------ Adapter 回调

    @Override
    public void onReasonToggle(Msg m) {
        m.reasonExpanded = !m.reasonExpanded;
        adapter.notifyDataSetChanged();
    }

    @Override
    public void onRetry(Msg errorMsg) {
        if (client != null) {
            Ui.toast(this, "正在回答中，请稍候");
            return;
        }
        int idx = msgs.indexOf(errorMsg);
        if (idx < 0) return;
        int userIdx = -1;
        for (int i = idx - 1; i >= 0; i--) {
            if (msgs.get(i).type == Msg.USER) {
                userIdx = i;
                break;
            }
        }
        if (userIdx < 0) {
            msgs.remove(idx);
            adapter.notifyDataSetChanged();
            return;
        }
        while (msgs.size() > userIdx + 1) {
            msgs.remove(msgs.size() - 1);
        }
        Msg a = Msg.ai();
        a.streaming = true;
        a.status = prefs.thinking() ? "正在重新思考…" : "正在重新生成…";
        msgs.add(a);
        adapter.notifyDataSetChanged();
        scrollToBottom(true);
        startRequest(a);
    }
}
