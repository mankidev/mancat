package com.mancat.engine.source;

import java.io.IOException;

public final class SourceException extends IOException {

    public enum Reason { BOT_PROTECTION, LOGIN_REQUIRED, HTTP_STATUS }

    public final Reason reason;
    public final int status;

    public SourceException(Reason reason, int status, String detail) {
        super(detail);
        this.reason = reason;
        this.status = status;
    }

    public static SourceException botProtection(String url) {
        return new SourceException(Reason.BOT_PROTECTION, 0, "bot protection at " + url);
    }

    public static SourceException loginRequired(String url) {
        return new SourceException(Reason.LOGIN_REQUIRED, 0, "login required at " + url);
    }

    public static SourceException httpStatus(int code, String url) {
        return new SourceException(Reason.HTTP_STATUS, code, "HTTP " + code + " at " + url);
    }
}
