package com.nyrds.lua;

import com.nyrds.LuaInterface;
import java.util.Collection;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaTableIO;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

@LuaInterface
public class LuaUtils {
    @LuaInterface
    public static LuaTable arrayToTable(Object[] array) {
        LuaTable result = new LuaTable();

        for(int i = 0; i < array.length; ++i)
            if(array[i] instanceof Object[])
                result.set(i+1, arrayToTable((Object[])array[i]));
            else if(array[i] instanceof Collection)
                result.set(i+1, CollectionToTable((Collection<? extends Object>) array[i]));
            else
                result.set(i+1, CoerceJavaToLua.coerce(array[i]));

        return result;
    }

    @LuaInterface
    public static LuaTable CollectionToTable(Collection<? extends Object> collection) {
        return arrayToTable(collection.toArray());
    }

    // save-data codec (bd v6cc): delegates into the luaj fork where LuaTable
    // internals are walked directly; scripts reach it as RPD.saveEncode /
    // RPD.saveDecode (commonClasses wraps saveDecode with the legacy-serpent
    // fallback so pre-swap saves keep loading)
    @LuaInterface
    public static String tableEncode(LuaValue table) {
        return LuaTableIO.encode(table);
    }

    @LuaInterface
    public static LuaTable tableDecode(String data) {
        return LuaTableIO.decode(data);
    }
}
