package com.cloudmusic.mod.ncm.dto;

import com.google.gson.annotations.SerializedName;
import java.util.List;

public class Album {
    @SerializedName("id")       public long id;
    @SerializedName("name")     public String name;
    @SerializedName("picUrl")   public String picUrl;
    @SerializedName("tns")      public List<String> translatedName;
}
