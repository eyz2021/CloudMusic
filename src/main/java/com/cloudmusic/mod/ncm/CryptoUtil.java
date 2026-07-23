package com.cloudmusic.mod.ncm;

import com.cloudmusic.mod.ncm.math.DigestUtils;
import com.cloudmusic.mod.ncm.math.Hex;
import com.google.gson.Gson;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * NetEase Cloud Music API encryption — weapi + eapi.
 * Ported from Binaryify/NeteaseCloudMusicApi.
 */
public class CryptoUtil {

    private static final String IV = "0102030405060708";
    private static final String PRESET_KEY = "0CoJUm6Qyw8W8jud";
    private static final String EAPI_KEY = "e82ckenh8dichen8";
    private static final String BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String PUBLIC_KEY =
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Gson GSON = new Gson();

    // ---- AES ----

    private static String aesEncrypt(String text, String mode, String key, String iv, String format) {
        try {
            Cipher cipher = Cipher.getInstance("AES/" + mode + "/PKCS5Padding");
            SecretKeySpec keySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES");
            if ("CBC".equalsIgnoreCase(mode)) {
                cipher.init(Cipher.ENCRYPT_MODE, keySpec, new IvParameterSpec(iv.getBytes(StandardCharsets.UTF_8)));
            } else {
                cipher.init(Cipher.ENCRYPT_MODE, keySpec);
            }
            byte[] enc = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
            if ("base64".equals(format)) return Base64.getEncoder().encodeToString(enc);
            return Hex.encodeHexString(enc).toUpperCase();
        } catch (Exception e) {
            throw new RuntimeException("AES encrypt failed", e);
        }
    }

    private static String aesEncryptBase64(String text, String mode, String key, String iv) {
        return aesEncrypt(text, mode, key, iv, "base64");
    }

    // ---- RSA ----

    private static String rsaEncrypt(String str, String publicKeyStr) {
        try {
            byte[] keyBytes = Base64.getDecoder().decode(publicKeyStr);
            X509EncodedKeySpec spec = new X509EncodedKeySpec(keyBytes);
            PublicKey pubKey = KeyFactory.getInstance("RSA").generatePublic(spec);
            Cipher cipher = Cipher.getInstance("RSA/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, pubKey);
            return Hex.encodeHexString(cipher.doFinal(str.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException("RSA encrypt failed", e);
        }
    }

    // ---- weapi ----

    public static String[] weapi(Object data) {
        String text = GSON.toJson(data);
        StringBuilder secKey = new StringBuilder();
        for (int i = 0; i < 16; i++) secKey.append(BASE62.charAt(RANDOM.nextInt(62)));

        String first = aesEncryptBase64(text, "cbc", PRESET_KEY, IV);
        String params = aesEncryptBase64(first, "cbc", secKey.toString(), IV);
        String encSecKey = rsaEncrypt(new StringBuilder(secKey.toString()).reverse().toString(), PUBLIC_KEY);

        return new String[] { params, encSecKey };
    }

    // ---- eapi ----

    public static String eapi(String url, Object data) {
        String text = data instanceof String ? (String) data : GSON.toJson(data);
        String message = "nobody" + url + "use" + text + "md5forencrypt";
        String digest = DigestUtils.md5Hex(message);
        String dataStr = url + "-36cd479b6b5-" + text + "-36cd479b6b5-" + digest;
        return aesEncrypt(dataStr, "ecb", EAPI_KEY, "", "hex");
    }
}
