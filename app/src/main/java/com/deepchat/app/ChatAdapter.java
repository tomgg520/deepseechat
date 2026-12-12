package com.deepchat.app;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

/** 三种条目的轻量 Adapter：用户气泡、AI 回答、错误卡片。 */
public final class ChatAdapter extends BaseAdapter {

    public interface Actions {
        void onReasonToggle(Msg m);

        void onRetry(Msg m);
    }

    private static final int REASON_TAIL = 1500;

    private final LayoutInflater inflater;
    private final List<Msg> data;
    private final Actions actions;

    public ChatAdapter(Context ctx, List<Msg> data, Actions actions) {
        this.inflater = LayoutInflater.from(ctx);
        this.data = data;
        this.actions = actions;
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Object getItem(int position) {
        return data.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getViewTypeCount() {
        return 3;
    }

    @Override
    public int getItemViewType(int position) {
        return data.get(position).type;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        final Msg m = data.get(position);
        if (convertView == null) {
            int layout;
            if (m.type == Msg.USER) {
                layout = R.layout.item_user;
            } else if (m.type == Msg.ERROR) {
                layout = R.layout.item_error;
            } else {
                layout = R.layout.item_ai;
            }
            convertView = inflater.inflate(layout, parent, false);
        }
        if (m.type == Msg.USER) {
            bindUser(convertView, m);
        } else if (m.type == Msg.ERROR) {
            bindError(convertView, m);
        } else {
            bindAi(convertView, m);
        }
        return convertView;
    }

    private void bindUser(View v, Msg m) {
        TextView bubble = (TextView) v.findViewById(R.id.bubble);
        bubble.setText(m.text);
    }

    private void bindError(View v, Msg m) {
        TextView err = (TextView) v.findViewById(R.id.errText);
        err.setText(m.error);
        TextView retry = (TextView) v.findViewById(R.id.retry);
        retry.setVisibility(View.VISIBLE);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                actions.onRetry(m);
            }
        });
    }

    private void bindAi(View v, Msg m) {
        TextView reasonBody = (TextView) v.findViewById(R.id.reasonBody);
        View reasonBox = v.findViewById(R.id.reasonBox);
        TextView reasonMore = (TextView) v.findViewById(R.id.reasonMore);
        View statusRow = v.findViewById(R.id.statusRow);
        TextView status = (TextView) v.findViewById(R.id.status);
        TextView answer = (TextView) v.findViewById(R.id.answer);
        TextView sources = (TextView) v.findViewById(R.id.sources);

        // ---- 深度思考区 ----
        boolean hasReason = m.reasoning != null && !m.reasoning.isEmpty();
        reasonBox.setVisibility(hasReason ? View.VISIBLE : View.GONE);
        if (hasReason) {
            String body = m.reasoning;
            if (m.streaming) {
                // 思考过程中只看最近的内容，像终端一样滚动
                if (body.length() > REASON_TAIL) {
                    body = "…" + body.substring(body.length() - REASON_TAIL);
                }
                reasonBody.setMaxLines(12);
                reasonBody.setEllipsize(TextUtils.TruncateAt.END);
                reasonMore.setVisibility(View.GONE);
            } else if (m.reasonExpanded) {
                reasonBody.setMaxLines(Integer.MAX_VALUE);
                reasonBody.setEllipsize(null);
                reasonMore.setVisibility(body.length() > 160 ? View.VISIBLE : View.GONE);
            } else {
                reasonBody.setMaxLines(4);
                reasonBody.setEllipsize(TextUtils.TruncateAt.END);
                reasonMore.setVisibility(body.length() > 160 ? View.VISIBLE : View.GONE);
            }
            reasonBody.setText(body);
            reasonMore.setText(m.reasonExpanded ? "收起" : "展开");

            View.OnClickListener toggle = new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    actions.onReasonToggle(m);
                }
            };
            reasonMore.setOnClickListener(toggle);
            reasonBox.setOnClickListener(toggle);
        }

        // ---- 状态行 ----
        boolean showStatus = m.streaming && (m.text == null || m.text.isEmpty());
        statusRow.setVisibility(showStatus ? View.VISIBLE : View.GONE);
        if (showStatus) {
            status.setText(m.status == null || m.status.isEmpty() ? "正在生成…" : m.status);
        }

        // ---- 正文 ----
        if (m.streaming) {
            // 流式期间用纯文本，避免每帧解析 Markdown
            answer.setText(m.text);
        } else {
            if (m.rendered == null || m.renderedFor != m.text.length()) {
                m.rendered = Markdown.render(m.text);
                m.renderedFor = m.text.length();
            }
            answer.setText(m.rendered);
        }

        // ---- 联网来源 ----
        boolean hasSources = m.sources != null && !m.sources.isEmpty();
        sources.setVisibility(hasSources ? View.VISIBLE : View.GONE);
        if (hasSources) sources.setText(m.sources);
    }
}
