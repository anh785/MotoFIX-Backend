package com.nhom6.motofix.enums;

public enum VoiceCallStatus {
    RINGING,
    ACTIVE,
    ENDED,
    REJECTED,
    MISSED,
    CANCELLED,
    FAILED;

    public boolean isTerminal() {
        return this == ENDED || this == REJECTED || this == MISSED || this == CANCELLED || this == FAILED;
    }

    public boolean isActiveOrRinging() {
        return this == RINGING || this == ACTIVE;
    }
}
