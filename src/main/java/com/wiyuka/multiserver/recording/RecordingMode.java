package com.wiyuka.multiserver.recording;

import java.util.Locale;

public enum RecordingMode {
    ALL, FOREGROUND, OFF;

    public String id() { return name().toLowerCase(Locale.ROOT); }
    public RecordingMode next() { return values()[(ordinal() + 1) % values().length]; }
}
