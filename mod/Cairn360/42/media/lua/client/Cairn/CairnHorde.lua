-- Cairn: spawn the game's real zombies around the player in batches (Cairn menu > World > Zombie horde)
CairnHorde = CairnHorde or {}
local left, onTick = 0, nil

function CairnHorde.stop()
    left = 0
    if onTick then Events.OnTick.Remove(onTick); onTick = nil end
end

function CairnHorde.spawn(n)
    CairnHorde.stop()
    left = math.max(0, math.floor(tonumber(n) or 0))
    if left <= 0 then return end
    onTick = function()
        local p = getPlayer()
        if not p or left <= 0 then CairnHorde.stop(); return end
        local batch = math.min(left, 250)
        -- groups of 25 at random spots in a ring 10-60 tiles out
        while batch > 0 do
            local k = math.min(batch, 25)
            local a = ZombRandFloat(0, 6.2831853)
            local r = ZombRandFloat(10, 60)
            local x = math.floor(p:getX() + math.cos(a) * r)
            local y = math.floor(p:getY() + math.sin(a) * r)
            pcall(addZombiesInOutfit, x, y, 0, k, nil, 50)
            batch = batch - k
            left = left - k
        end
        if left <= 0 then CairnHorde.stop() end
    end
    Events.OnTick.Add(onTick)
end
