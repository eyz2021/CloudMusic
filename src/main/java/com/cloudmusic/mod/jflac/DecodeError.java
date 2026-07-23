package com.cloudmusic.mod.jflac;

import java.io.IOException;

public class DecodeError extends IOException {

    public DecodeError(String message) {
        super(message);
    }

}
