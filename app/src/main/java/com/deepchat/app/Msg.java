package com.deepchat.app;

/** 一条消息。字段全部公开，简单直接，方便 ListView 直接读取。 */
public final class Msg {

    public static final int USER = 0;
    public static final int AI = 1;
    public static final int ERROR = 2;

    public int type;
    /** 用户输入的文本，或 AI 的回答正文 */
    public String text = "";
    /** 深度思考内容（reasoning_content） */
    public String reasoning = "";
    /** 服务端工具调用记录（server_tool_calls 原始 JSON 数组字符串），联网模式多轮对话必须原样回传 */
    public String serverToolCalls = "";
    /** 联网搜索来源，已排版好的文本 */
    public String sources = "";
    /** 错误提示 */
    public String error = "";
    /** 状态提示，例如「正在联网搜索…」 */
    public String status = "";

    public boolean streaming;
    public boolean reasonExpanded;

    /** Markdown 渲染缓存，避免滚动时重复解析 */
    public CharSequence rendered;
    public int renderedFor = -1;

    public static Msg user(String text) {
        Msg m = new Msg();
        m.type = USER;
        m.text = text;
        return m;
    }

    public static Msg ai() {
        Msg m = new Msg();
        m.type = AI;
        return m;
    }

    public static Msg error(String message) {
        Msg m = new Msg();
        m.type = ERROR;
        m.error = message;
        return m;
    }
}
