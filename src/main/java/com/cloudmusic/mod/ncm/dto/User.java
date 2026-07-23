package com.cloudmusic.mod.ncm.dto;

import com.google.gson.annotations.SerializedName;

/** User profile from NetEase API */
public class User {
    @SerializedName("userId")     public long id;
    @SerializedName("nickname")   public String name;
    @SerializedName("avatarUrl")  public String avatarUrl;
    @SerializedName("signature")  public String signature;
    @SerializedName("vipType")    public int vip;
}
