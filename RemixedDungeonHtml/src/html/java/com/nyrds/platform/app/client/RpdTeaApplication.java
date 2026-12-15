package com.nyrds.platform.app.client;

import com.badlogic.gdx.ApplicationListener;
import com.github.xpenatan.gdx.backends.teavm.TeaApplication;
import com.github.xpenatan.gdx.backends.teavm.TeaApplicationConfiguration;

/**
 * TeaApplication with RPD's preload listener (bd nc4c): the boot manifest is
 * the boot-critical subset and the saved-locale file is queued dynamically.
 * See RpdPreloadApplicationListener; the deferred bulk streams after the app
 * starts (Game.create kicks assets_deferred.txt).
 */
public class RpdTeaApplication extends TeaApplication {

    public RpdTeaApplication(ApplicationListener listener, TeaApplicationConfiguration config) {
        super(listener, config);
    }

    @Override
    protected ApplicationListener createDefaultPreloadAppListener() {
        return new RpdPreloadApplicationListener();
    }
}
