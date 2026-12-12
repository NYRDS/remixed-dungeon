package com.watabou.pixeldungeon.ui;

import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.scenes.PixelScene;

public class IconButton extends RedButton {

    public IconButton(int label, Image icon) {
        super(label);
        icon(icon);
    }

    public IconButton(String label) {
        super(label);
    }

    // the label must not run under the right-side icon
    @Override
    protected float labelMaxWidthPadding() {
        if (icon != null) {
            float margin = (height - text.baseLine()) / 2;
            return Math.max(8, margin * 2 + icon.width + 2);
        }
        return super.labelMaxWidthPadding();
    }

    @Override
    public void layout() {
        super.layout();
        if (icon != null) {
            float margin = (height - text.baseLine()) / 2;

            // the label may wrap/shrink (TextButton clamp) - center the
            // measured text, not the single-line baseline (ms locale pushed
            // a 3-line label out of the button)
            text.setX(PixelScene.align(PixelScene.uiCamera, x + margin));
            text.setY(PixelScene.align(PixelScene.uiCamera,
                    y + (height - text.height()) / 2));


            icon.setX(PixelScene.align(PixelScene.uiCamera, x + width - margin - icon.width));
            icon.setY(PixelScene.align(PixelScene.uiCamera, y + (height - icon.height()) / 2));
        }
    }
}
