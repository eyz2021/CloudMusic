package com.cloudmusic.mod.ncm.dto;

import com.google.gson.annotations.SerializedName;
import java.util.ArrayList;
import java.util.List;

/** A single song/track from NetEase API */
public class Music {
    @SerializedName("id")       public long id;
    @SerializedName("name")     public String name;
    @SerializedName("ar")       public List<Artist> artists = new ArrayList<>();
    @SerializedName("al")       public Album album = new Album();
    @SerializedName("dt")       public long duration;    // ms
    @SerializedName("publishTime") public long publishTime;
    @SerializedName("alia")     public List<String> aliasName = new ArrayList<>();

    public String getArtistsName() {
        if (artists == null || artists.isEmpty()) return "Unknown";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < artists.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(artists.get(i).name);
        }
        return sb.toString();
    }

    public String getDurationString() {
        long sec = duration / 1000;
        return String.format("%d:%02d", sec / 60, sec % 60);
    }

    public String getCoverUrl(int size) {
        if (album != null && album.picUrl != null) {
            return album.picUrl + "?param=" + size + "y" + size;
        }
        return "";
    }

    @Override
    public String toString() {
        return name + " - " + getArtistsName();
    }
}
