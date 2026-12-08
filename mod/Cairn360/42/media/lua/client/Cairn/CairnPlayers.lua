-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn360 - split screen with a controller.

    The game itself lets a free controller join as the next local player: press A on it in game
    and player 2 starts, in split screen. Cairn gives every local player their own 3D iso view
    (Java side). This file only tells player 1 when a controller is plugged in that could join,
    once each time one shows up, so nobody has to know the trick.

    Turning: a player on a controller flicks the right stick left or right (while not aiming, not
    driving and with no menu open) to turn their own 3D iso view by 90 degrees; holding the right
    stick down for a second puts the view back to the game's angle.
]]

CairnPlayers = CairnPlayers or {}
local P = CairnPlayers

local function api() return CairnAPI end

-- "connected|free|freeName|players" -> table, or nil
function P.info()
    local a = api()
    if not (a and a.controllers) then return nil end
    local ok, s = pcall(a.controllers)
    if not ok or type(s) ~= "string" then return nil end
    local f = {}
    for part in string.gmatch(s .. "|", "([^|]*)|") do table.insert(f, part) end
    return { connected = tonumber(f[1]) or 0, free = tonumber(f[2]) or 0, name = f[3] or "", players = tonumber(f[4]) or 0 }
end

local function hintOn()
    if not (CairnOptions and CairnOptions.get) then return true end
    local ok, v = pcall(CairnOptions.get, "padJoinHint", true)
    return not ok or v ~= false
end

local lastFree = 0
local tick = 0
local startedAt = nil

local function check()
    local player = getPlayer and getPlayer() or nil
    if not player then lastFree = 0 return end
    local info = P.info()
    if not info then return end
    -- a moment after the game starts, so the note isn't lost under the loading fade
    if startedAt and getTimestampMs() - startedAt < 4000 then return end
    local free = info.free
    if free > lastFree and info.players < 4 and hintOn() then
        local who = "player " .. (info.players + 1)
        local msg = "Controller connected: press A on it to join as " .. who .. " (split screen, own 3D iso view - flick the right stick to turn it)"
        print("[Cairn] " .. msg .. (info.name ~= "" and (" - " .. info.name) or ""))
        pcall(function() player:setHaloNote(msg, 140, 230, 210, 600) end)
    end
    lastFree = free
end

Events.OnGameStart.Add(function()
    startedAt = getTimestampMs()
    lastFree = 0
end)

Events.OnTick.Add(function()
    tick = tick + 1
    if tick % 60 ~= 0 then return end       -- about once a second
    pcall(check)
end)

-- ---------------------------------------------------------------- turning with a controller

local FLICK, REARM, HOLD_MS = 0.75, 0.35, 900
local stick = {}   -- per player: { armed, downSince, resetDone }

local function padTurnOn()
    if not (CairnOptions and CairnOptions.get) then return true end
    local ok, v = pcall(CairnOptions.get, "padTurn", true)
    return not ok or v ~= false
end

local function menuOpen(i)
    local js = JoypadState and JoypadState.players and JoypadState.players[i + 1]
    if js and js.focus then return true end
    return false
end

function P.padTurnTick()
    local a = api()
    if not (a and a.turnView and a.mode) or not padTurnOn() then return end
    local okm, mode = pcall(a.mode)
    if not okm or mode ~= "iso" then return end
    for i = 0, 3 do
        local p = getSpecificPlayer and getSpecificPlayer(i) or nil
        local joy = p and p:getJoypadBind() or -1
        if p and joy and joy >= 0 and not p:isDead() then
            local st = stick[i] or { armed = true }
            stick[i] = st
            local busy = p:isAiming() or p:getVehicle() ~= nil or menuOpen(i)
            local x = getJoypadAimingAxisX(joy) or 0
            local y = getJoypadAimingAxisY(joy) or 0
            if busy then
                st.armed = false; st.downSince = nil
            elseif math.abs(x) < REARM and math.abs(y) < REARM then
                st.armed = true; st.downSince = nil; st.resetDone = false
            elseif st.armed and math.abs(x) > FLICK and math.abs(x) > math.abs(y) then
                st.armed = false
                pcall(a.turnView, i, x > 0 and 1 or -1)
            elseif y > FLICK and math.abs(y) > math.abs(x) then
                st.armed = false
                st.downSince = st.downSince or getTimestampMs()
                if not st.resetDone and getTimestampMs() - st.downSince > HOLD_MS then
                    st.resetDone = true
                    pcall(a.resetTurn, i)
                end
            end
        else
            stick[i] = nil
        end
    end
end

Events.OnTick.Add(function() pcall(P.padTurnTick) end)
