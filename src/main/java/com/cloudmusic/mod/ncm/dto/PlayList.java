package com.cloudmusic.mod.ncm.dto;

import com.google.gson.annotations.SerializedName;
import java.util.ArrayList;
import java.util.List;

/** Playlist from NetEase API */
public class PlayList {
    @SerializedName("id")           public long id;
    @SerializedName("name")         public String name;
    @SerializedName("coverImgUrl")  public String coverUrl;
    @SerializedName("trackCount")   public int trackCount;
    @SerializedName("playCount")    public long playCount;
    @SerializedName("description")  public String description;
    @SerializedName("creator")      public User creator;
    @SerializedName("subscribed")   public boolean subscribed;

    public transient List<Music> songs = new ArrayList<>();
    public transient boolean songsLoaded;

    @Override
    public String toString() {
        return name + " (" + trackCount + " tracks)";
    }
}
