package com.nyrds.pixeldungeon.windows;

import com.watabou.noosa.Gizmo;
import com.watabou.noosa.ui.Component;
import java.util.ArrayList;
import java.util.List;

/**
 * Created by mike on 10.05.2018.
 * This file is part of Remixed Pixel Dungeon.
 */
public abstract class BasicBox extends Component{
    protected boolean dirty = true;

    @Override
    public void measure() {
        if (dirty) {
            List<Gizmo> snapshot = new ArrayList<>(members);
            for (Gizmo gizmo: snapshot) {
                if (gizmo instanceof Component) {
                    ((Component) gizmo).measure();
                }
            }

            _measure();
            dirty = false;

            //GLog.i("%s: %dx%d",getClass().getSimpleName(), (int)width(),(int)height());
        }
    }

    @Override
    public float width() {
        measure();
        return super.width();
    }

    @Override
    public float height() {
        measure();
        return super.height();
    }

    @Override
    public Gizmo add(Gizmo g) {
        dirty = true;

        if(g instanceof Component) {
            ((Component)g).measure();
        }

        return super.add(g);
    }

    @Override
    public void remove(Gizmo g) {
        dirty = true;
        super.remove(g);
        if(g instanceof Component) {
            ((Component)g).measure();
        }
    }

    protected abstract void _measure();

    // the right edge of the drawn content (children only - the boxes' width
    // bookkeeping carries the trailing-gap/alignWidth phantom, see
    // ScriptedWindow.overflowDump)
    public float contentRight() {
        float right = 0;
        List<Gizmo> snapshot = new ArrayList<>(members);
        for(Gizmo g : snapshot) {
            if (g instanceof BasicBox) {
                // nested boxes carry the same phantom in their bookkeeping -
                // recurse into the drawn content
                right = Math.max(right, ((BasicBox) g).contentRight());
            } else if (g instanceof IPlaceable) {
                IPlaceable p = (IPlaceable) g;
                right = Math.max(right, p.getX() + p.width());
            }
        }
        return right;
    }

    @Override
    public void layout() {
        dirty = true;

        List<Gizmo> snapshot = new ArrayList<>(members);
        for (Gizmo gizmo: snapshot) {
            if (gizmo instanceof Component) {
                ((Component) gizmo).layout();
            }
        }

        super.layout();
        measure();
        //GLog.i("layout : %s",getClass().getSimpleName());
    }
}
