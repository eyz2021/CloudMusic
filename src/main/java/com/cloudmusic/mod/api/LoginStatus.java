package com.cloudmusic.mod.api;

/**
 * QR login polling status codes returned by NeteaseCloudMusicApi.
 */
public enum LoginStatus {
    /** QR code has expired, need to generate a new one */
    EXPIRED(800, "二维码已过期，请重新获取"),

    /** Waiting for user to scan the QR code */
    WAITING(801, "请使用网易云音乐 App 扫码登录"),

    /** QR code has been scanned, waiting for user to confirm on phone */
    SCANNED(802, "扫描成功，请在手机上确认登录"),

    /** Login successful, cookie is returned */
    SUCCESS(803, "登录成功！"),

    /** Network error or API unreachable */
    ERROR(-1, "网络错误，请检查 API 服务是否启动");

    private final int code;
    private final String message;

    LoginStatus(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    /** Resolve from check API response code */
    public static LoginStatus fromCode(int code) {
        for (LoginStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return ERROR;
    }
}
