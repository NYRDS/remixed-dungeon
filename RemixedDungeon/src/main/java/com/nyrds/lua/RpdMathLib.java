package com.nyrds.lua;

import com.watabou.utils.Random;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.LibFunction;
import org.luaj.vm2.lib.jse.JseMathLib;

public class RpdMathLib extends JseMathLib {

    public RpdMathLib() {
    }
    public LuaValue call(LuaValue modname, LuaValue env) {
        super.call(modname, env);
        LuaValue math = env.get("math");
        math.set("random", new random());
        return math;
    }

    // routes through the seeded game stream (watabou.utils.Random) - a private
    // java.util.Random here would silently break lockstep determinism
    static class random extends LibFunction {
        public LuaValue call() {
            return valueOf( Random.nextStreamDouble() );
        }
        public LuaValue call(LuaValue a) {
            int m = a.checkint();
            if (m<1) argerror(1, "interval is empty");
            return valueOf( 1 + Random.nextStreamInt(m) );
        }
        public LuaValue call(LuaValue a, LuaValue b) {
            int m = a.checkint();
            int n = b.checkint();

            if(n == m) {
                return a;
            }

            if (n<m) {
                n = n ^ m ^ (m = n);
            }

            return valueOf( m + Random.nextStreamInt(n+1-m) );
        }

    }
}
