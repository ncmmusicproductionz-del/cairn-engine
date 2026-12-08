-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Developer bridge, Lua side (host/DevBridge.java). Only active when the game was started for testing
    (-Dcairn.devbridge=1, set by tools\ingame\run_ingame.ps1); in a normal game CairnAPI.devStart does nothing
    and this file only checks once.

    Each request is Lua code. It runs here, on the game's main thread (also on menus and while paused), and
    its return values come back as text. Shortcuts for requests, in the global table `dev`:
      dev.shot("name")        grab the next frame (UI included) to Zomboid\cairn\tickets\name.png
      dev.tp(x, y, z)         put the player there
      dev.look("Dusk")        apply a Look (Look tab presets)
      dev.set("key", "value") a Cairn setting      dev.get("key")
      dev.turn(steps)         turn the iso view by steps of 45 or 90 degrees   dev.mode("iso"|"off")
      dev.log(n)              the last n lines Cairn printed
]]
local started = false
local function api() return CairnAPI end

dev = dev or {}
local grabName = nil
function dev.shot(name)
    grabName = tostring(name or ("dev_" .. getTimestampMs()))
    return "will grab " .. grabName .. ".png on the next frame (Zomboid/cairn/tickets)"
end
function dev.tp(x, y, z)
    local p = getPlayer()
    if not p then return "no player" end
    pcall(function() p:teleportTo(x, y, z or 0) end)
    p:setX(x); p:setY(y); p:setZ(z or 0)
    return string.format("player at %.1f, %.1f, %d", x, y, z or 0)
end
function dev.look(name) return CairnLooks and CairnLooks.apply(name) and ("look " .. name) or "no such look" end
function dev.set(k, v) local a = api(); if a and a.setSetting then a.setSetting(k, tostring(v)) end return k .. " = " .. tostring(v) end
function dev.get(k) local a = api(); return a and a.setting and a.setting(k) or "" end
function dev.turn(n) local a = api(); for _ = 1, math.abs(n or 1) do pcall(a.turnView, 0, (n or 1) > 0 and 1 or -1) end return "turned " .. tostring(n) end
function dev.mode(m) local a = api(); return "mode " .. tostring(a and a.setMode and a.setMode(m)) end
function dev.log(n) local a = api(); return a and a.devLog and a.devLog(n or 30) or "" end

Events.OnPostUIDraw.Add(function()
    if grabName and CairnAPI and CairnAPI.ticketShot then pcall(CairnAPI.ticketShot, grabName); grabName = nil end
end)

local function serialize(ok, ...)
    local n = select("#", ...)
    local out = {}
    for i = 1, n do out[#out + 1] = tostring((select(i, ...))) end
    return (ok and "" or "ERROR: ") .. table.concat(out, "\t")
end

local function service()
    local a = api()
    if not (a and a.devNext) then return end
    if not started then started = true; pcall(a.devStart) end
    for _ = 1, 4 do                                    -- a few requests per tick at most
        local req = a.devNext()
        if not req or req == "" then return end
        local nl = string.find(req, "\n", 1, true)
        local id, code = tonumber(string.sub(req, 1, nl - 1)), string.sub(req, nl + 1)
        -- a test run: a Lua error in a request must come back as text, not stop the game in the debugger
        pcall(function() UIManager.setShowLuaDebuggerOnError(false) end)
        local fn, err = loadstring(code)
        if not fn then fn, err = loadstring("return " .. code) end
        local text
        if not fn then text = "ERROR: " .. tostring(err)
        else text = serialize(pcall(fn)) end
        a.devReply(id, text)
    end
end

Events.OnTickEvenPaused.Add(service)
if Events.OnFETick then Events.OnFETick.Add(service) end
