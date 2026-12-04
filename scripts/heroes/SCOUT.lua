---
--- Scout subclass power (was HeroSubClass.hasteLevel): the permanent haste
--- tick.
---
local hero = require "scripts/lib/hero"

return hero.init{
    hasteLevel = function(self, cls, chr)
        return 1
    end,
}
