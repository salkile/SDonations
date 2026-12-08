package com.salkile.sdonations.skin;

import java.awt.image.BufferedImage;

/**
 * Decoded 64x64 skin.
 *
 * @param image  the skin atlas
 * @param slim   {@code true} for the Alex (3px arm) model
 */
public record SkinData(BufferedImage image, boolean slim) {

    public boolean isValid() {
        return image != null && image.getWidth() >= 64 && image.getHeight() >= 32;
    }
}
