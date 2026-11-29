package com.watabou.pixeldungeon.scenes;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.noosa.Camera;

class PixelCamera extends Camera {

    PixelCamera(float zoom) {
        super(
                (int) (GameLoop.width - Math.ceil(GameLoop.width / zoom) * zoom) / 2,
                (int) (GameLoop.height - Math.ceil(GameLoop.height / zoom) * zoom) / 2,
                (int) Math.ceil(GameLoop.width / zoom),
                (int) Math.ceil(GameLoop.height / zoom),
                zoom);
    }

    @Override
    protected void updateMatrix() {

        // symmetric snap: round distributes the sub-pixel remainder evenly instead
        // of floor's down-left bias, so a gliding sprite steps uniformly
        float sx = Math.round((scroll.x + shakeX) * zoom) / zoom;
        float sy = Math.round((scroll.y + shakeY) * zoom) / zoom;

        matrix[0] = +zoom * invW2;
        matrix[5] = -zoom * invH2;

        matrix[12] = -1 + x * invW2 - sx * matrix[0];
        matrix[13] = +1 - y * invH2 - sy * matrix[5];
    }
}
