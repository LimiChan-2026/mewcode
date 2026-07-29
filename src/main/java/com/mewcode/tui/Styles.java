package com.mewcode.tui;

import com.mewcode.tui.tea.ANSI256Color;
import com.mewcode.tui.tea.Style;

public final class Styles {
    public static final Style TITLE = new Style(new ANSI256Color(81), true, false);
    public static final Style MUTED = new Style(new ANSI256Color(245), false, true);
    public static final Style USER = new Style(new ANSI256Color(114), true, false);
    public static final Style ERROR = new Style(new ANSI256Color(203), true, false);
    public static final Style STATUS = new Style(new ANSI256Color(110), false, false);
    public static final Style TOOL = new Style(new ANSI256Color(80), true, false);
    public static final Style TOOL_RESULT = new Style(new ANSI256Color(250), false, false);
    private Styles() { }
}
