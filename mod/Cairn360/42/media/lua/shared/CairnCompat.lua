-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn360 - compatibility layer for AtomicHD's scripts (ARF, Distant Horizons, FarSight,
    3D View Director, Iso / Overview 3D, Found footage, name picker).

    Those scripts were written against ATOMICSTEXTURES3D's Lua globals. Cairn provides the same
    names on top of its own Java API (CairnAPI):
      PZ3D        active, cameraMode([n]), toggle, togglePerspective, inVehicle, dead, mapUi ...
      PZ3DGarden  setting / setSetting / flag / setFlag (Cairn's settings) and identify (names)
    plus the OnPZ3DMode event ("enter" / "exit" when the 3D view turns on or off).

    Do not run Cairn together with ATOMICSTEXTURES3D: both define these names.
]]

Cairn = Cairn or {}
local C = Cairn

local function log(msg) print("[Cairn] " .. tostring(msg)) end

function C.api() return CairnAPI end

if not CairnAPI then
    log("Java side not loaded - is ZombieBuddy installed and the Cairn jar approved?")
end

-- ------------------------------------------------------------------ event
pcall(function() LuaEventManager.AddEvent("OnPZ3DMode") end)

-- ------------------------------------------------------------------ PZ3D
if PZ3D and not PZ3D.__cairn then
    log("another mod already defines PZ3D (ATOMICSTEXTURES3D?) - Cairn's compatibility layer stays off")
    return
end

PZ3D = PZ3D or {}
local P = PZ3D
P.__cairn = true

local function api() return CairnAPI end

function P.active()
    local a = api()
    return a ~= nil and a.active() == true
end

--- cameraMode() -> 0 off, 2 a 3D view (iso). Cairn has no first person.
--- cameraMode(n) switches (and turns 3D on): 1 (first person in PZ3D) gives iso 3D, 2 iso 3D
function P.cameraMode(n)
    local a = api()
    if not a then return 0 end
    if n ~= nil then a.setCameraMode(n) end
    return a.cameraMode()
end

function P.toggle() local a = api(); if a then a.toggle() end end
function P.togglePerspective() local a = api(); if a then a.togglePerspective() end end
function P.inVehicle() local a = api(); return a ~= nil and a.inVehicle() == true end
function P.dead() local a = api(); return a == nil or a.dead() == true end
function P.transitionMillis() local a = api(); return a and a.transitionMillis() or 600 end
function P.mode() local a = api(); return a and a.mode() or "off" end

--- true while the world map is open (AtomicHD's scripts pause some work then)
function P.mapUi()
    local ok, open = pcall(function() return ISWorldMap_instance ~= nil and ISWorldMap_instance:isVisible() end)
    return ok and open == true
end

-- ------------------------------------------------------------------ PZ3DGarden (settings + names)
PZ3DGarden = PZ3DGarden or {}
local G = PZ3DGarden
G.__cairn = true

function G.setting(key) local a = api(); return a and a.setting(key) or "" end
function G.setSetting(key, value) local a = api(); if a then a.setSetting(key, value == nil and "" or tostring(value)) end end
function G.flag(key) local a = api(); return a ~= nil and a.flag(key) == true end
function G.setFlag(key, on) local a = api(); if a then a.setFlag(key, on == true) end end
-- the name picker: Cairn finds what the 3D view shows at the crosshair / mouse
function G.look() end
function G.identify(useMouse, mx, my) local a = api(); return a and a.identify(useMouse == true, mx or -1, my or -1) or "" end
-- texture installation hooks of the PZ3D garden models (not part of Cairn)
function G.ready() return true end
function G.check() return false end
function G.rebuild() end
function G.hasTexture() return true end
function G.baseTextures() return "" end
function G.neededExtras() return "" end
function G.neededRugs() return "" end

-- ------------------------------------------------------------------ enter / exit events
local wasActive = false
Events.OnTick.Add(function()
    local now = P.active()
    if now == wasActive then return end
    wasActive = now
    local player = getPlayer and getPlayer() or nil
    triggerEvent("OnPZ3DMode", player, now and "enter" or "exit")
end)

-- ------------------------------------------------------------------ console helpers
function Cairn_status()
    local a = api()
    local s = a and a.status() or "Java side not loaded"
    log(s)
    return s
end

function Cairn_view(name)
    local a = api()
    if a and name then a.setMode(name) end
    return a and a.mode() or "off"
end
