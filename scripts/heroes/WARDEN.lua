---
--- Warden subclass power (was HeroSubClass.dewBonus): one extra dew charge.
---
local hero = require "scripts/lib/hero"

return hero.init{
    dewBonus = function(self, cls, chr)
        return 1
    end,
}
