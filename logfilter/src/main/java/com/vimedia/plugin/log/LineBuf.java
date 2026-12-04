package com.vimedia.plugin.log;

import java.util.ArrayList;
import java.util.List;

final class LineBuf {
    final List<Object> events = new ArrayList<Object>();
    final StringBuilder text = new StringBuilder();
    boolean dropColorTail;
}
