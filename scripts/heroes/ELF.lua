---
--- Elf class powers (were HeroClass.dewBonus/hasteLevel): one extra dew
--- charge and the permanent haste tick.
---
local hero = require "scripts/lib/hero"

return hero.init{
    dewBonus = function(self, cls, chr)
        return 1
    end,

    hasteLevel = function(self, cls, chr)
        return 1
    end,
}
