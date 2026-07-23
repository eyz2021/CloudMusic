package com.cloudmusic.mod.ncm.dto;

import com.google.gson.annotations.SerializedName;
import java.util.List;

public class Artist {
    @SerializedName("id")   public long id;
    @SerializedName("name") public String name;
    @SerializedName("tns")  public List<String> translatedName;
    @SerializedName("alias") public List<String> aliasName;
}
