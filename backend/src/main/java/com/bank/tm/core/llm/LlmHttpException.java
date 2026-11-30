package com.bank.tm.core.llm;

/** Uç noktanın 2xx dışı yanıtı. */
public class LlmHttpException extends IllegalStateException {

    private final int status;

    public LlmHttpException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() { return status; }

    /** İstek içeriği reddedildi (ör. model görsel kabul etmiyor); yetki ve sunucu hataları buna girmez. */
    public boolean rejectedContent() {
        return status == 400 || status == 413 || status == 415 || status == 422;
    }
}
