-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn360 - the Cairn menu (also the Atomic Rendering Framework settings window)
    Mod Author: AtomicHD (aka ZED) - youtube.com/atomichd

    A window drawn by hand (switches, sliders, dropdowns, chips, live cards), its tabs in groups:
      Basics   - Home (views, quick settings, news), Graphics, Performance & memory (your PC,
                 live memory, the game's memory limit, lighter and faster switches), World,
                 Camera & keys
      Create   - Photo mode, Maps
      Add-ons  - Shaders (ARF packs), Packs (texture and model packs), Sprites
      More     - Experimental, Debug
    The search box at the top of the sidebar finds any setting in any tab.
    Every setting is the same one as in Options > Mods (they stay in sync and are saved there).

    Open: hold F7 (a tap still changes the view), Shift+F7, the bindable key in Keys, the Shaders
    button at the top of the screen, the controller menu (hold L3), or ARF_panel() / Cairn_menu().
    Mouse: click, drag sliders, scroll the wheel, drag the scrollbar. Controller: D-pad / left stick
    to move, left/right to change, A to open or toggle, LB/RB to change tab, B to close.
]]
require "ISUI/ISUIElement"
require "ISUI/ISTextEntryBox"

local ARF = PZ3DRenderFramework
ArfSettings = ISUIElement:derive("ArfSettings")
ArfSettings.instance = nil

-- ---------------------------------------------------------------- look

local FONT = UIFont.Small or UIFont.Code
local TITLEFONT = UIFont.Medium or FONT
local FONT_SIZES = { { "Normal", UIFont.Small or UIFont.Code }, { "Large", UIFont.Medium or UIFont.Small }, { "Compact", UIFont.Code or UIFont.Small } }
-- The menu's colours come from a theme (Home > Menu style). Every colour is one table that the
-- theme fills in place, so rows built earlier pick up a new theme at once.
local THEMES = {
    -- Warm stone and copper (default): solid panels, easy to read over the game.
    { id = "cairn", name = "Cairn (stone and copper)", c = {
        bg = { 0.075, 0.078, 0.082, 0.98 }, panel = { 0.125, 0.128, 0.132, 1 }, card = { 0.105, 0.108, 0.112, 1 },
        title = { 0.058, 0.060, 0.064, 1 }, border = { 0.25, 0.25, 0.25, 0.9 },
        tabHot = { 0.135, 0.135, 0.138, 1 }, tabOn = { 0.185, 0.155, 0.135, 1 },
        header = { 0.105, 0.108, 0.112, 1 }, headerHot = { 0.15, 0.15, 0.155, 1 },
        rowHot = { 1.00, 1.00, 1.00, 0.035 }, frame = { 0.165, 0.168, 0.172, 1 }, frameHot = { 0.215, 0.215, 0.22, 1 },
        button = { 0.185, 0.185, 0.19, 1 }, buttonHot = { 0.66, 0.39, 0.24, 1 },
        accent = { 0.95, 0.60, 0.37, 1 }, accentDim = { 0.76, 0.45, 0.27, 1 }, off = { 0.27, 0.27, 0.28, 1 },
        text = { 0.96, 0.95, 0.93, 1 }, dim = { 0.72, 0.71, 0.69, 1 }, faint = { 0.52, 0.52, 0.51, 1 },
        good = { 0.55, 0.86, 0.60, 1 }, warn = { 1.00, 0.55, 0.42, 1 }, season = { 0.98, 0.78, 0.42, 1 }, focus = { 1.00, 0.82, 0.62, 1 } } },
    -- Frosted, see-through "liquid glass" (default). prerender adds the sheen and rim light.
    { id = "glass", name = "Liquid glass (frosted)", c = {
        bg = { 0.07, 0.08, 0.11, 0.86 }, panel = { 1.00, 1.00, 1.00, 0.07 }, card = { 1.00, 1.00, 1.00, 0.06 },
        title = { 1.00, 1.00, 1.00, 0.06 }, border = { 1.00, 1.00, 1.00, 0.28 },
        tabHot = { 1.00, 1.00, 1.00, 0.10 }, tabOn = { 1.00, 1.00, 1.00, 0.18 },
        header = { 1.00, 1.00, 1.00, 0.08 }, headerHot = { 1.00, 1.00, 1.00, 0.14 },
        rowHot = { 1.00, 1.00, 1.00, 0.07 }, frame = { 1.00, 1.00, 1.00, 0.10 }, frameHot = { 1.00, 1.00, 1.00, 0.17 },
        button = { 1.00, 1.00, 1.00, 0.12 }, buttonHot = { 0.35, 0.62, 1.00, 0.55 },
        accent = { 0.40, 0.70, 1.00, 1 }, accentDim = { 0.22, 0.52, 0.98, 0.85 }, off = { 1.00, 1.00, 1.00, 0.16 },
        text = { 1.00, 1.00, 1.00, 1 }, dim = { 0.86, 0.88, 0.93, 1 }, faint = { 0.68, 0.71, 0.78, 1 },
        good = { 0.45, 0.92, 0.62, 1 }, warn = { 1.00, 0.62, 0.42, 1 }, season = { 1.00, 0.80, 0.40, 1 }, focus = { 0.75, 0.88, 1.00, 1 } } },
    -- The game's own windows: black glass, square corners, a thin grey frame, white-cream type and one brick red.
    { id = "zomboid", name = "Zomboid (the game's own windows)", c = {
        bg = { 0.040, 0.040, 0.042, 0.95 }, panel = { 0.100, 0.100, 0.104, 1 }, card = { 0.070, 0.070, 0.074, 1 },
        title = { 0.025, 0.025, 0.028, 1 }, border = { 0.62, 0.62, 0.62, 0.55 },
        tabHot = { 0.12, 0.12, 0.125, 1 }, tabOn = { 0.20, 0.10, 0.09, 1 },
        header = { 0.085, 0.085, 0.09, 1 }, headerHot = { 0.14, 0.14, 0.145, 1 },
        rowHot = { 1.00, 1.00, 1.00, 0.04 }, frame = { 0.13, 0.13, 0.135, 1 }, frameHot = { 0.20, 0.20, 0.21, 1 },
        button = { 0.16, 0.16, 0.17, 1 }, buttonHot = { 0.46, 0.17, 0.15, 1 },
        accent = { 0.80, 0.32, 0.27, 1 }, accentDim = { 0.52, 0.20, 0.17, 1 }, off = { 0.24, 0.24, 0.25, 1 },
        text = { 0.94, 0.93, 0.88, 1 }, dim = { 0.70, 0.69, 0.65, 1 }, faint = { 0.48, 0.48, 0.46, 1 },
        good = { 0.52, 0.80, 0.50, 1 }, warn = { 0.95, 0.62, 0.30, 1 }, season = { 0.92, 0.76, 0.40, 1 }, focus = { 0.95, 0.80, 0.55, 1 } } },
    { id = "ember", name = "Ember (warm amber)", c = {
        bg = { 0.055, 0.050, 0.047, 0.97 }, panel = { 0.095, 0.085, 0.078, 1 }, card = { 0.085, 0.077, 0.071, 1 },
        title = { 0.070, 0.063, 0.058, 1 }, border = { 0.30, 0.25, 0.20, 0.85 },
        tabHot = { 0.15, 0.13, 0.11, 1 }, tabOn = { 0.20, 0.15, 0.10, 1 },
        header = { 0.12, 0.105, 0.095, 1 }, headerHot = { 0.17, 0.145, 0.12, 1 },
        rowHot = { 1.00, 0.62, 0.22, 0.07 }, frame = { 0.14, 0.125, 0.11, 1 }, frameHot = { 0.20, 0.175, 0.15, 1 },
        button = { 0.16, 0.14, 0.12, 1 }, buttonHot = { 0.55, 0.32, 0.12, 1 },
        accent = { 1.00, 0.63, 0.24, 1 }, accentDim = { 0.62, 0.37, 0.14, 1 }, off = { 0.26, 0.23, 0.21, 1 },
        text = { 0.97, 0.94, 0.90, 1 }, dim = { 0.70, 0.65, 0.59, 1 }, faint = { 0.50, 0.46, 0.42, 1 },
        good = { 0.60, 0.88, 0.52, 1 }, warn = { 1.00, 0.45, 0.35, 1 }, season = { 1.00, 0.78, 0.36, 1 }, focus = { 1.00, 0.86, 0.45, 1 } } },
    { id = "classic", name = "Classic (slate and teal)", c = {
        bg = { 0.055, 0.065, 0.085, 0.96 }, panel = { 0.085, 0.10, 0.13, 1 }, card = { 0.075, 0.09, 0.115, 1 },
        title = { 0.07, 0.085, 0.11, 1 }, border = { 0.26, 0.31, 0.38, 0.80 },
        tabHot = { 0.15, 0.19, 0.24, 1 }, tabOn = { 0.13, 0.17, 0.22, 1 },
        header = { 0.11, 0.135, 0.175, 0.95 }, headerHot = { 0.15, 0.185, 0.235, 1 },
        rowHot = { 0.30, 0.80, 0.74, 0.07 }, frame = { 0.12, 0.145, 0.185, 1 }, frameHot = { 0.17, 0.21, 0.26, 1 },
        button = { 0.14, 0.17, 0.22, 1 }, buttonHot = { 0.20, 0.42, 0.42, 1 },
        accent = { 0.36, 0.86, 0.78, 1 }, accentDim = { 0.22, 0.52, 0.48, 1 }, off = { 0.24, 0.27, 0.32, 1 },
        text = { 0.93, 0.95, 0.97, 1 }, dim = { 0.60, 0.65, 0.72, 1 }, faint = { 0.42, 0.46, 0.52, 1 },
        good = { 0.50, 0.88, 0.62, 1 }, warn = { 1.00, 0.76, 0.38, 1 }, season = { 1.00, 0.66, 0.30, 1 }, focus = { 1.00, 0.82, 0.40, 1 } } },
    { id = "midnight", name = "Midnight (deep blue)", c = {
        bg = { 0.035, 0.045, 0.085, 0.97 }, panel = { 0.065, 0.08, 0.14, 1 }, card = { 0.06, 0.072, 0.125, 1 },
        title = { 0.045, 0.058, 0.105, 1 }, border = { 0.24, 0.29, 0.50, 0.85 },
        tabHot = { 0.10, 0.13, 0.23, 1 }, tabOn = { 0.13, 0.16, 0.30, 1 },
        header = { 0.08, 0.10, 0.18, 1 }, headerHot = { 0.12, 0.15, 0.26, 1 },
        rowHot = { 0.55, 0.62, 1.00, 0.08 }, frame = { 0.10, 0.12, 0.21, 1 }, frameHot = { 0.15, 0.18, 0.30, 1 },
        button = { 0.11, 0.135, 0.24, 1 }, buttonHot = { 0.30, 0.34, 0.66, 1 },
        accent = { 0.58, 0.66, 1.00, 1 }, accentDim = { 0.34, 0.39, 0.70, 1 }, off = { 0.20, 0.22, 0.32, 1 },
        text = { 0.93, 0.94, 1.00, 1 }, dim = { 0.62, 0.66, 0.82, 1 }, faint = { 0.44, 0.47, 0.62, 1 },
        good = { 0.52, 0.90, 0.75, 1 }, warn = { 1.00, 0.60, 0.50, 1 }, season = { 1.00, 0.75, 0.42, 1 }, focus = { 0.85, 0.88, 1.00, 1 } } },
    { id = "toxic", name = "Toxic (acid green)", c = {
        bg = { 0.040, 0.055, 0.040, 0.97 }, panel = { 0.07, 0.095, 0.07, 1 }, card = { 0.062, 0.085, 0.062, 1 },
        title = { 0.05, 0.07, 0.05, 1 }, border = { 0.24, 0.36, 0.20, 0.85 },
        tabHot = { 0.11, 0.15, 0.10, 1 }, tabOn = { 0.14, 0.21, 0.10, 1 },
        header = { 0.09, 0.12, 0.085, 1 }, headerHot = { 0.13, 0.18, 0.11, 1 },
        rowHot = { 0.62, 0.95, 0.30, 0.07 }, frame = { 0.11, 0.15, 0.10, 1 }, frameHot = { 0.16, 0.22, 0.14, 1 },
        button = { 0.12, 0.16, 0.11, 1 }, buttonHot = { 0.36, 0.55, 0.16, 1 },
        accent = { 0.66, 0.96, 0.32, 1 }, accentDim = { 0.40, 0.60, 0.18, 1 }, off = { 0.21, 0.25, 0.20, 1 },
        text = { 0.93, 0.98, 0.90, 1 }, dim = { 0.64, 0.72, 0.60, 1 }, faint = { 0.45, 0.52, 0.42, 1 },
        good = { 0.66, 0.96, 0.40, 1 }, warn = { 1.00, 0.62, 0.32, 1 }, season = { 1.00, 0.80, 0.35, 1 }, focus = { 0.95, 1.00, 0.55, 1 } } },
    { id = "bloodmoon", name = "Blood moon (crimson)", c = {
        bg = { 0.060, 0.035, 0.038, 0.97 }, panel = { 0.10, 0.06, 0.065, 1 }, card = { 0.09, 0.055, 0.06, 1 },
        title = { 0.075, 0.045, 0.048, 1 }, border = { 0.42, 0.20, 0.22, 0.85 },
        tabHot = { 0.17, 0.09, 0.10, 1 }, tabOn = { 0.24, 0.10, 0.11, 1 },
        header = { 0.13, 0.075, 0.08, 1 }, headerHot = { 0.19, 0.10, 0.11, 1 },
        rowHot = { 0.95, 0.32, 0.30, 0.08 }, frame = { 0.15, 0.09, 0.095, 1 }, frameHot = { 0.22, 0.13, 0.14, 1 },
        button = { 0.17, 0.10, 0.105, 1 }, buttonHot = { 0.60, 0.18, 0.18, 1 },
        accent = { 0.98, 0.34, 0.32, 1 }, accentDim = { 0.62, 0.20, 0.20, 1 }, off = { 0.27, 0.20, 0.21, 1 },
        text = { 0.98, 0.93, 0.92, 1 }, dim = { 0.74, 0.62, 0.61, 1 }, faint = { 0.54, 0.43, 0.42, 1 },
        good = { 0.62, 0.90, 0.55, 1 }, warn = { 1.00, 0.70, 0.35, 1 }, season = { 1.00, 0.72, 0.40, 1 }, focus = { 1.00, 0.80, 0.55, 1 } } },
}
local C = {}
for k, v in pairs(THEMES[1].c) do C[k] = { v[1], v[2], v[3], v[4] } end
-- old names some rows still use
C.titleHi = C.headerHot; C.tab = C.frame; C.grab = C.accent; C.check = C.accent
local themeId = "cairn"
local menuOpacity = 1

local function applyTheme(id)
    local t = THEMES[1]
    for _, th in ipairs(THEMES) do if th.id == id then t = th end end
    themeId = t.id
    for k, v in pairs(t.c) do
        local c = C[k]
        if not c then c = {}; C[k] = c end
        c[1], c[2], c[3], c[4] = v[1], v[2], v[3], v[4]
    end
end
local PAD = 10
local ROWH = 26
local TITLEH = 48
local TABH = 26
local TOOLH = 30
local W, H = 1040, 780
local SIDEW = 224          -- the sidebar with the tabs and the search box
local SIDEROW = 42
local GROUPH = 20          -- a group's name above its tabs

local function now() return getTimestampMs() end
local function clamp(v, a, b) if v < a then return a elseif v > b then return b end return v end
local function call(name, ...) return ARF.call and ARF.call(name, ...) or nil end
local function str(v) return type(v) == "string" and v or "" end
local function split(t, s) return ARF.split and ARF.split(t, s) or {} end
local function fmt(v, step)
    if type(v) ~= "number" then return tostring(v) end
    if step and step >= 1 and math.floor(v) == v then return tostring(math.floor(v)) end
    if step and step >= 0.1 then return string.format("%.1f", v) end
    if step and step >= 0.01 then return string.format("%.2f", v) end
    return string.format("%.3f", v)
end

-- ---------------------------------------------------------------- settings (Options > Mods values)

local saveAt = nil
local function getOpt(id, fallback) return ARF.getVal and ARF.getVal(id, fallback) or fallback end
local function setOpt(id, value)
    if not ARF.options then return end
    pcall(function() ARF.options:getOption(id):setValue(value) end)
    pcall(ARF.push)
    if id == "showButton" and ARF.button then pcall(function() ARF.button:setVisible(value == true) end) end
    saveAt = now() + 800   -- save shortly after the last change
end
local function flushSave()
    if saveAt and now() >= saveAt then
        saveAt = nil
        pcall(function() PZAPI.ModOptions:save() end)
    end
end

-- ---------------------------------------------------------------- presets

local PRESETS = {
    { name = "Low",    desc = "For older graphics cards: 67% render scale, no reflections or volumetric light.",
      v = { renderScale = 5, motionBlur = 0.25, reflections = false, volumetricLight = false, sharpen = 0.5, targetFps = 1 } },
    { name = "Medium", desc = "85% render scale, reflections and volumetric light on, light motion blur.",
      v = { renderScale = 3, motionBlur = 0.35, reflections = true, volumetricLight = true, sharpen = 0.4, targetFps = 1 } },
    { name = "High",   desc = "Native resolution, every effect on.",
      v = { renderScale = 1, motionBlur = 0.35, reflections = true, volumetricLight = true, sharpen = 0.35, targetFps = 1 } },
    { name = "Ultra",  desc = "Native resolution, every effect on, the pack's highest profile.",
      v = { renderScale = 1, motionBlur = 0.4, reflections = true, volumetricLight = true, sharpen = 0.3, targetFps = 1 }, profile = "HIGH" },
    { name = "Auto 60 FPS", desc = "Everything on; ARF lowers its own effect quality to hold 60 FPS.",
      v = { renderScale = 1, motionBlur = 0.35, reflections = true, volumetricLight = true, sharpen = 0.35, targetFps = 4 } },
}

local function presetIndex()
    for i, p in ipairs(PRESETS) do
        local same = true
        for k, v in pairs(p.v) do
            local cur = getOpt(k, nil)
            if type(v) == "number" and type(cur) == "number" then
                if math.abs(cur - v) > 0.001 then same = false end
            elseif cur ~= v then same = false end
        end
        if same then return i end
    end
    return 0
end

local function applyPreset(i)
    local p = PRESETS[i]
    if not p then return end
    for k, v in pairs(p.v) do setOpt(k, v) end
    if p.profile then
        for _, n in ipairs(split(str(call("profiles")), "\n")) do
            if n == p.profile then call("setProfile", n) end
        end
    end
end

-- ---------------------------------------------------------------- shader packs

local MODES = { "ARF shader packs", "Minecraft packs (Iris)", "Off (ARF default look)" }

local function packLists()
    local arf, iris = {}, {}
    for _, line in ipairs(split(str(call("allPacks")), "\n")) do
        local name, kind = line:match("^(.*)|(%a+)$")
        if name and kind == "arf" then table.insert(arf, name)
        elseif name and kind == "iris" then table.insert(iris, name) end
    end
    return arf, iris
end

local function currentMode()
    local sel = str(call("selectedAny"))
    if sel == "" then return 3 end
    return str(call("kind", sel)) == "iris" and 2 or 1
end

-- ---------------------------------------------------------------- rows

-- A row: { kind = "section"|"check"|"slider"|"combo"|"button"|"buttons"|"text"|"wrap"|"perf"|"key"|"sep",
--          label, tip, get(), set(v), ... }. Sections own the rows after them until the next section.

local function sec(id, label, open) return { kind = "section", id = id, label = label, defaultOpen = open } end
-- Rows that know their default ("def") show a dot when changed and reset on a right-click; rows
-- with a "pid" are saved in settings profiles.
local function check(label, id, tip) return { kind = "check", label = label, tip = tip, pid = "o:" .. id, get = function() return getOpt(id, true) == true end, set = function(v) setOpt(id, v) end } end
local function slider(label, id, min, max, step, def, tip)
    return { kind = "slider", label = label, tip = tip, min = min, max = max, step = step, def = def, pid = "o:" .. id,
        get = function() return tonumber(getOpt(id, def)) or def end, set = function(v) setOpt(id, v) end }
end
local function comboOpt(label, id, items, tip)
    return { kind = "combo", label = label, tip = tip, items = function() return items end,
        get = function() return tonumber(getOpt(id, 1)) or 1 end, set = function(i) setOpt(id, i) end }
end

local function graphicsRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    -- Preset
    add(sec("preset", "Preset", true))
    add({ kind = "combo", label = "Preset", tip = "One choice for render scale, motion blur, reflections, volumetric light and auto quality. Change anything below and it shows Custom.",
        items = function() local t = {} for _, p in ipairs(PRESETS) do table.insert(t, p.name) end; if presetIndex() == 0 then table.insert(t, 1, "Custom") end return t end,
        get = function() local i = presetIndex(); return i == 0 and 1 or i end,
        set = function(i) local off = presetIndex() == 0 and 1 or 0; applyPreset(i - off) end })
    add({ kind = "wrap", color = C.dim, text = function() local i = presetIndex(); return i > 0 and PRESETS[i].desc or "Custom settings." end })
    -- Shaders
    add(sec("shaders", "Shaders", true))
    add({ kind = "combo", label = "Mode", tip = "ARF packs are made for this engine. Minecraft (Iris/OptiFine) packs run through AtomicsShaders. Off = ARF's own default look.",
        items = function() return MODES end, get = currentMode,
        set = function(i)
            local arf, iris = packLists()
            if i == 3 then call("select", "")
            elseif i == 1 and arf[1] then call("select", arf[1])
            elseif i == 2 and iris[1] then call("select", iris[1]) end
            self:dirty()
        end })
    add({ kind = "combo", label = "Shader pack", arrows = true, tip = "Packs in Zomboid/shaderpacks. Drop a folder or .zip there and press Rescan.",
        items = function()
            local arf, iris = packLists()
            local m = currentMode()
            if m == 3 then return { "(ARF default look)" } end
            local list = m == 2 and iris or arf
            return #list > 0 and list or { "(no packs found)" }
        end,
        get = function()
            local sel = str(call("selectedAny"))
            local arf, iris = packLists()
            local list = currentMode() == 2 and iris or arf
            for i, n in ipairs(list) do if n == sel then return i end end
            return 1
        end,
        set = function(i)
            local arf, iris = packLists()
            local m = currentMode()
            local list = m == 2 and iris or arf
            if m ~= 3 and list[i] then call("select", list[i]) end
            self:dirty()
        end })
    add({ kind = "buttons", items = {
        { "Rescan", function() call("reload"); self:dirty() end, "Look for new packs and reload the current one." },
        { "Reset options", function() call("resetOptions"); self:dirty() end, "Put this pack's options back to its defaults." },
        { "Install bundled packs", function() if ARF_installExample then ARF_installExample() end; self:dirty() end, "Write the twelve bundled ARF packs and the format guide to Zomboid/shaderpacks." },
    } })
    add({ kind = "text", color = C.text, text = function()
        if currentMode() == 2 then return str(call("selectedAny")) .. ", Minecraft shader pack" end
        local info = split(str(call("packInfo")), "|")
        local title = (info[1] and info[1] ~= "") and info[1] or "ARF default"
        if info[3] and info[3] ~= "" then title = title .. ", by " .. info[3] end
        return title
    end })
    add({ kind = "wrap", color = C.dim, text = function()
        if currentMode() == 2 then return "Options for Minecraft packs go in Zomboid/shaderpacks/<pack>.txt (lines like profile=MEDIUM), then press Rescan. " .. str(call("irisStatus")) end
        local info = split(str(call("packInfo")), "|")
        return info[4] or ""
    end })
    add({ kind = "text", color = C.good, text = function() return str(call("status")) end })
    -- Shader options
    add(sec("packopts", "Shader options", false))
    if currentMode() ~= 2 then
        local profiles = split(str(call("profiles")), "\n")
        if #profiles > 0 then
            add({ kind = "combo", label = "Profile", tip = "The pack's own presets. Options a profile does not set go back to their defaults.",
                items = function() return profiles end,
                get = function() local cur = str(call("profile")); for i, n in ipairs(profiles) do if n == cur then return i end end; return 1 end,
                set = function(i) call("setProfile", profiles[i]); self:dirty() end })
        end
        for _, line in ipairs(split(str(call("options")), "\n")) do
            if line == "-" then
                add({ kind = "sep" })
            elseif line ~= "" then
                local f = split(line, "|")
                local id, kind, label, tip = f[1], f[2], (f[4] ~= "" and f[4] or f[1]), f[5]
                local min, max, step = tonumber(f[6]) or 0, tonumber(f[7]) or 1, tonumber(f[8]) or 0.05
                local function cur()
                    for _, l in ipairs(split(str(call("options")), "\n")) do
                        local g = split(l, "|")
                        if g[1] == id then return g[3] end
                    end
                    return f[3]
                end
                if kind == "bool" then
                    add({ kind = "check", label = label, tip = tip, get = function() return cur() == "true" end, set = function(v) call("setOption", id, v and "true" or "false") end })
                elseif kind == "choice" then
                    local values = split(f[9] or "", ",")
                    add({ kind = "combo", label = label, tip = tip, items = function() return values end,
                        get = function() local c = cur(); for i, n in ipairs(values) do if n == c then return i end end; return 1 end,
                        set = function(i) call("setOption", id, values[i]) end })
                else
                    if kind == "int" then step = math.max(1, step) end
                    add({ kind = "slider", label = label, tip = tip, min = min, max = max, step = step, deferred = true,
                        get = function() return tonumber(cur()) or min end,
                        set = function(v) call("setOption", id, kind == "int" and tostring(math.floor(v + 0.5)) or fmt(v, step)) end })
                end
            end
        end
    else
        add({ kind = "wrap", color = C.dim, text = function() return "Minecraft packs keep their options in a text file next to the pack." end })
    end
    -- Lighting
    add(sec("lighting", "Lighting", false))
    add(check("Atomic Rendering Framework", "enabled", "Off = Cairn's own lighting, no ARF post-processing."))
    add(check("PBR lighting", "pbr", "Sharp highlights and metal/rough surfaces on the world."))
    add(slider("Specular strength", "specular", 0, 2, 0.05, 0.35, "How strong highlights and reflections are."))
    add(check("Wet surfaces in rain", "wet", "Outdoor ground darkens and turns glossy while it rains, then dries."))
    add(check("HDR scene buffer", "hdr", "Keeps highlights brighter than white for bloom and tonemapping."))
    add(check("Post-processing without a pack", "post", "ARF's default look: bloom, tonemap, FXAA."))
    -- Effects
    add(sec("effects", "Effects", false))
    add(check("Screen-space reflections (heavy)", "reflections", "Wet streets and puddles reflect the world. The most expensive effect."))
    add(check("Volumetric light (heavy)", "volumetricLight", "Sun shafts, haze, lamp glow, flashlight and headlight beams. Expensive."))
    add(slider("Camera motion blur", "motionBlur", 0, 1, 0.05, 0.35, "Blur when the camera moves fast. Your arms and weapon stay sharp. 0 = off."))
    add(slider("Sharpening", "sharpen", 0, 1, 0.05, 0.35, "Sharpens the upscaled image."))
    -- Performance
    add(sec("perf", "Performance", true))
    add(comboOpt("3D render scale", "renderScale", ARF.RENDER_SCALE_NAMES or { "100%" }, "Draw the 3D world at a lower resolution and upscale it with sharpening. Biggest FPS gain on weaker graphics cards."))
    add(comboOpt("Auto quality target", "targetFps", ARF.FPS_TARGET_NAMES or { "Off" }, "ARF lowers its own effect quality to hold this frame rate."))
    add({ kind = "perf" })
    return rows
end

local function controlRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    add(sec("keys", "Keyboard", true))
    add({ kind = "key", label = "Open this menu (extra key)", id = "panelKey", tip = "Holding F7 (or Shift+F7) always opens it. Bind another key here if you like: click, then press a key. Escape cancels." })
    add({ kind = "text", color = C.dim, text = function() return "F7 tap = next view (3D iso, off)    hold F7 / Shift+F7 = this menu    Ctrl+F7 = photo mode" end })
    add({ kind = "text", color = C.dim, text = function() return "F8 = next shader pack    F6 = hide sprites without a model" end })
    add({ kind = "text", color = C.dim, text = function() return "[ and ] = turn the iso view    Backspace = reset it    hold Left Alt = free cursor" end })
    add(sec("pad", "Controllers and split screen", true))
    add({ kind = "wrap", color = C.text, text = function()
        return "A controller plays the 3D iso view with the game's own layout. Plug in another and press A on it in game: it joins as the next player in split screen, with its own 3D iso view (up to four players). F7 and the mouse stay with player 1. Each controller player turns their view with a flick of the right stick; hold it down for a second to put it back."
    end })
    add({ kind = "check", label = "Show 'press A to join' when a controller is free",
        tip = "A short note on screen when a controller is plugged in that isn't playing yet.",
        get = function() return not (CairnOptions and CairnOptions.get) or CairnOptions.get("padJoinHint", true) == true end,
        set = function(v) if CairnOptions and CairnOptions.set then CairnOptions.set("padJoinHint", v) end end })
    add({ kind = "check", label = "Controllers turn their 3D iso view with the right stick",
        tip = "Flick the right stick left or right (not while aiming, driving or in a menu) to turn by 90 degrees; hold it down for a second to reset.",
        get = function() return not (CairnOptions and CairnOptions.get) or CairnOptions.get("padTurn", true) == true end,
        set = function(v) if CairnOptions and CairnOptions.set then CairnOptions.set("padTurn", v) end end })
    add({ kind = "text", color = C.good, text = function()
        local raw = ""
        pcall(function() if CairnAPI and CairnAPI.controllers then raw = CairnAPI.controllers() end end)
        local f = split(str(raw), "|")
        local n, free, players = tonumber(f[1]) or 0, tonumber(f[2]) or 0, tonumber(f[4]) or 0
        if n == 0 then return "No controller plugged in." end
        return n .. " controller" .. (n == 1 and "" or "s") .. " plugged in, " .. free .. " free to join  |  local players: " .. players
    end })
    return rows
end

local function debugRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    add(sec("status", "Status", true))
    add({ kind = "text", color = C.dim, text = function() return "Build " .. str(call("build")) end })
    add({ kind = "wrap", color = C.text, text = function() return str(call("describe")) end })
    add({ kind = "wrap", color = C.good, text = function() return str(call("timing")) end })
    add({ kind = "perf" })
    add(sec("errors", "Last error", true))
    add({ kind = "wrap", color = C.warn, text = function() local e = str(call("lastError")); return e ~= "" and e or "none" end })
    add(sec("tools", "Tools", true))
    add({ kind = "buttons", items = {
        { "Try 3D again", function() ccall("retry3D"); toast("Trying the 3D view again. Press F7 if it stays off.") end, "After repeated errors Cairn switches its 3D view off for the session. This lets it try again without restarting the game." },
        { "Reload shaders", function() call("reload") end, "" },
        { "Print status to console", function() if ARF_status then ARF_status() end end, "" },
    } })
    add(check("Reload packs when their files change", "hotReload", "For pack authors: edit, save, see it in game."))
    add({ kind = "wrap", color = C.dim, text = function() return "Packs folder: " .. str(call("folder")) end })
    return rows
end

-- ---------------------------------------------------------------- Cairn's own options (Options > Mods > Cairn360)

local function capi() return CairnAPI end
local function ccall(name, ...)
    local a = CairnAPI
    if not (a and a[name]) then return nil end
    local ok, v = pcall(a[name], ...)
    if ok then return v end
    return nil
end
-- the saved menu style; the first time this version runs, everyone moves to the new Cairn style
-- once (another style can still be picked in Home > Menu style afterwards)
local function savedTheme()
    if str(ccall("setting", "ui.cairnOnce")) ~= "1" then
        ccall("setSetting", "ui.theme", "cairn")
        ccall("setSetting", "ui.cairnOnce", "1")
        return "cairn"
    end
    return str(ccall("setting", "ui.theme"))
end
local function cget(id, def)
    local o = CairnOptions
    if o and o.get then return o.get(id, def) end
    return def
end
local function cset(id, v)
    local o = CairnOptions
    if o and o.set then o.set(id, v) end
end
-- Cairn's own flags (Zomboid/cairn/settings.properties), for the experiments
local function xget(id, def)
    local a = CairnAPI
    if not (a and a.flagOr) then return def end
    local ok, v = pcall(a.flagOr, id, def)
    if ok then return v == true end
    return def
end
local function xset(id, v)
    local a = CairnAPI
    if a and a.setFlag then pcall(a.setFlag, id, v == true) end
end
local function xcheck(label, id, def, tip)
    return { kind = "check", label = label, tip = tip, def = def == true, pid = "x:" .. id, get = function() return xget(id, def) end, set = function(v) xset(id, v) end }
end
local function ccheck(label, id, def, tip)
    return { kind = "check", label = label, tip = tip, def = def == true, pid = "c:" .. id, get = function() return cget(id, def) == true end, set = function(v) cset(id, v) end }
end
local function NEW(r) r.isNew = true; return r end
local function cslider(label, id, min, max, step, def, tip)
    return { kind = "slider", label = label, tip = tip, min = min, max = max, step = step, def = def, pid = "c:" .. id,
        get = function() return tonumber(cget(id, def)) or def end, set = function(v) cset(id, v) end }
end
-- a number in Cairn's own settings (Zomboid/cairn/settings.properties)
local function cflagSlider(label, id, min, max, step, def, tip)
    return { kind = "slider", label = label, tip = tip, min = min, max = max, step = step, def = def, pid = "s:" .. id,
        get = function() return tonumber(str(ccall("setting", id))) or def end, set = function(v) ccall("setSetting", id, tostring(math.floor(v + 0.5))) end }
end
local function ccombo(label, id, items, def, tip)
    return { kind = "combo", label = label, tip = tip, def = def or 1, pid = "c:" .. id, items = function() return type(items) == "function" and items() or items end,
        get = function() return tonumber(cget(id, def or 1)) or (def or 1) end, set = function(i) cset(id, i) end }
end

-- is a row away from its default?
local function modified(r)
    if r.def == nil or not r.get then return false end
    local ok, v = pcall(r.get)
    if not ok then return false end
    if r.kind == "slider" then return math.abs((tonumber(v) or 0) - r.def) > (r.step or 0.01) * 0.5 end
    return v ~= r.def
end

local function toast(msg, color)
    local w = ArfSettings.instance
    if w then w.toastMsg = tostring(msg); w.toastAt = now(); w.toastColor = color or C.good end
end

local function copy(text)
    local ok = pcall(function() Clipboard.setClipboard(text) end)
    toast(ok and ("Copied: " .. text) or ("Could not reach the clipboard: " .. text), ok and C.good or C.warn)
end

local function pretty(kind)
    local s = tostring(kind):gsub("_", " "):lower()
    return (s:gsub("^%l", string.upper))
end

-- sprite pictures, cached by name (false = none)
local thumbs = {}
local function thumb(name)
    local t = thumbs[name]
    if t == nil then
        t = false
        pcall(function()
            local x = tryGetTexture and tryGetTexture(name) or getTexture(name)
            if x then t = x end
        end)
        if not t then
            pcall(function()
                local s = getSprite(name)
                local x = s and s:getTextureForCurrentFrame(IsoDirections.N)
                if x then t = x end
            end)
        end
        thumbs[name] = t
    end
    return t or nil
end

local VIEWS = { off = "Off (the game's own view)", iso = "3D iso", third = "Overview", first = "First person" }

local function seasonInfo()
    local f = split(str(ccall("seasonInfo")), "|")
    return f[1] or "", f[2] or "", f[3] or ""
end

local function packName(id)
    return (tostring(id or ""):gsub("_", " "))
end

-- ---------------------------------------------------------------- Cairn tab

local function rowsOf(fn)
    return function(self)
        local rows = {}
        local function add(r) table.insert(rows, r) end
        fn(self, add)
        return rows
    end
end

-- the performance mode (Home and Performance & memory share it)
local function perfModeRow(self)
    return { kind = "combo", label = "Performance mode", tip = "Potato: integrated graphics, the lightest 3D. Low: no shadows or occlusion. Balanced: shadows, occlusion and every foliage card. High: sharper, longer shadows, detailed roofs, a bigger world. Ultra: everything at its best. Picking one sets everything below; you can still change single settings after. The same choice is on the main menu.",
        items = function()
            local t = {}
            local info = CairnOptions and CairnOptions.pcInfo and CairnOptions.pcInfo()
            for i, n in ipairs((CairnOptions and CairnOptions.TIER_NAMES) or { "Potato", "Low", "Balanced", "High", "Ultra" }) do
                table.insert(t, n .. ((info and info.tier == i) and "  (recommended)" or ""))
            end
            return t
        end,
        get = function()
            local t = CairnOptions and CairnOptions.currentTier and CairnOptions.currentTier()
            if not t then local info = CairnOptions and CairnOptions.pcInfo and CairnOptions.pcInfo(); t = info and info.tier or 3 end
            return t
        end,
        set = function(i)
            if CairnOptions and CairnOptions.applyTier then CairnOptions.applyTier(i, true) end
            toast((((CairnOptions and CairnOptions.TIER_NAMES) or {})[i] or "") .. " mode applied. Cairn checks the frame rate in 3D for the next 30 seconds and steps down once if it can't keep up.")
            self:dirty()
        end }
end

-- The game's own look (vanilla): where Cairn draws the game's sprites and light exactly as the game does
local LOOKS = { { "off", "Off (Cairn's lighting and 3D art everywhere)" }, { "iso", "3D iso view (any turn)" },
    { "photo", "3D iso view and photo mode" }, { "all", "Every view" } }
local function lookRow(self)
    return { kind = "combo", label = "Vanilla look",
        tip = "Where Cairn looks exactly like the game: every surface is the game's own sprite with the game's own light and colours - no sun shading or shadows, no colour grading, no Cairn foliage cards or texture packs, a black void around the world. Cairn's 3D roofs stay, wearing the game's roof tiles. Model packs (3D models for game sprites) still show, and a shader pack you pick (F8) still runs. Turning the view ([ and ]) and photo mode keep the game's art. Off: Cairn's own lighting and 3D art.",
        items = function() local t = {} for _, l in ipairs(LOOKS) do table.insert(t, l[2]) end return t end,
        get = function()
            local v = str(ccall("setting", "vanillaLook"))
            if v == "" then v = "photo" end
            for i, l in ipairs(LOOKS) do if l[1] == v then return i end end
            return 3
        end,
        set = function(i)
            ccall("setSetting", "vanillaLook", LOOKS[i][1])
            toast(i == 1 and "Cairn's own look everywhere." or ("The game's own look: " .. LOOKS[i][2]:lower() .. ". The 3D world rebuilds with the game's sprites."))
            self:dirty()
        end }
end

-- a number in Cairn's own settings (Zomboid/cairn/settings.properties)
local function nslider(label, key, min, max, step, def, tip)
    return { kind = "slider", label = label, tip = tip, min = min, max = max, step = step, def = def, pid = "s:" .. key,
        get = function() return tonumber(str(ccall("setting", key))) or def end,
        set = function(v) ccall("setSetting", key, tostring(v)) end }
end

-- the live memory readout, read twice a second: { used, max, ram, rec, gc, file, fileXmx, backup, world, cells, lodgpu }
local memCache, memAt = nil, 0
local function memory()
    if memCache and now() - memAt < 500 then return memCache end
    local m = {}
    for k, v in str(ccall("memory")):gmatch("(%w+)=([^|]*)") do m[k] = tonumber(v) or v end
    memAt = now()
    memCache = m
    return m
end
local function gb(mb) mb = tonumber(mb) or 0; if mb >= 1024 then return string.format("%.1f GB", mb / 1024) end return string.format("%d MB", math.floor(mb + 0.5)) end

-- What's new in this version (the title screen's news), for the Home tab
local function newsRows(add)
    local news = CairnMainMenu and CairnMainMenu.NEWS and CairnMainMenu.NEWS[1]
    if not news then return end
    add(sec("h_news", "What's new", true))
    add({ kind = "news", news = news })
end

-- opens another tab by its name (the sidebar's order can change)
local function goTab(self, name)
    for i, t in ipairs(ArfSettings.TABS_FOR_TEST or {}) do if t[1] == name then self:setTab(i) return end end
end

local function startPhoto()
    if CairnAPI and CairnAPI.togglePhoto then
        if ArfSettings and ArfSettings.toggle then pcall(ArfSettings.toggle) end
        CairnAPI.togglePhoto()
    end
end

-- ---------------------------------------------------------------- Look tab (Cairn's picture finishing)

-- every Look setting: key (look.<key> in Cairn's settings), default
local LOOK_KEYS = { { "volumetric", 0.5 }, { "mist", 0.25 }, { "wet", 0.7 }, { "panini", 0.5 }, { "bounce", 0.6 }, { "lampHaze", 0.6 }, { "cloudShadow", 0.5 },
    { "exposure", 0 }, { "contrast", 1 }, { "saturation", 1 }, { "warmth", 0 }, { "tint", 0 },
    { "tonemap", 1 }, { "bloom", 0.5 }, { "sharpen", 0.3 }, { "vignette", 1 }, { "grain", 0 },
    { "fringe", 0 }, { "aoStrength", 1 }, { "shafts", 0.4 }, { "dof", 0 },
}
local LOOK_PRESETS = {
    { "Game", "The game's own picture, exactly as in 2D: nothing added. The fastest.", {}, game = true },
    { "Reference", "Clean daylight like a 3D render: long soft sun shadows, crisp detail, true colours with a little warmth, no vignette.",
        { exposure = 0.5, contrast = 1.0, saturation = 1.02, warmth = 0.3, tonemap = 3, bloom = 0.15, sharpen = 0.45, vignette = 0, aoStrength = 1.15, bounce = 1.0 },
        flags = { isoShadows = true, isoLowSun = true, isoBlobs = true } },
    { "Cairn", "Cairn's own look: soft filmic contrast, light bloom and sharpening.", {} },
    { "Vivid", "Brighter, richer colour and crisper detail. Great for sunny days.",
        { exposure = 0.15, contrast = 1.08, saturation = 1.3, sharpen = 0.5, bloom = 0.6 } },
    { "Cinematic", "Filmic tone curve, warm highlights, glow, a little grain and lens fringe.",
        { contrast = 1.12, saturation = 0.9, warmth = 0.25, tonemap = 2, bloom = 0.9, vignette = 1.4, grain = 0.2, fringe = 0.35 } },
    { "Bleak", "Washed-out survival look: cold, low colour, heavy shade.",
        { exposure = -0.1, contrast = 1.1, saturation = 0.55, warmth = -0.35, tint = -0.1, vignette = 1.5, aoStrength = 1.3, bloom = 0.3 } },
    { "Golden hour", "Warm, soft sunlight that glows.",
        { exposure = 0.1, saturation = 1.1, warmth = 0.6, tint = 0.1, bloom = 1.2, vignette = 1.2 } },
    { "True colour", "Neutral tone curve that keeps the game's colours: no vignette, no glow.",
        { tonemap = 3, vignette = 0, bloom = 0, sharpen = 0.2 } },
    { "Noir", "Black and white, hard contrast, film grain.",
        { saturation = 0, contrast = 1.3, vignette = 1.8, grain = 0.4, bloom = 0.6 } },
    { "Miniature", "Tilt-shift: the iso view looks like a model town, bright and colourful.",
        { saturation = 1.35, contrast = 1.1, exposure = 0.1, dof = 0.8, sharpen = 0.5, vignette = 0.6 } },
    -- new looks for the isometric 3D view
    { "Storybook", "Soft, warm and glowing, like a picture book: gentle contrast, golden light, lilac shade.",
        { exposure = 0.12, contrast = 0.92, saturation = 1.15, warmth = 0.35, tint = 0.12, bloom = 1.1, sharpen = 0.15, vignette = 0.8 } },
    { "Moonlit", "Cold blue night light even by day: dark, quiet and lonely.",
        { exposure = -0.45, contrast = 1.15, saturation = 0.6, warmth = -0.7, tint = 0.05, bloom = 0.7, vignette = 1.6 } },
    { "Overcast", "Flat grey daylight, muted colours, no glare: a cloudy Kentucky afternoon.",
        { exposure = -0.05, contrast = 0.88, saturation = 0.7, warmth = -0.1, bloom = 0.1, sharpen = 0.25, vignette = 0.7 } },
    { "Comic", "Punchy colour, hard contrast and crisp edges, like an inked comic page.",
        { contrast = 1.35, saturation = 1.45, sharpen = 0.9, bloom = 0.2, vignette = 0.5, tonemap = 3 } },
    { "Sepia", "Old photograph: brown tones, faded light, film grain.",
        { saturation = 0.15, warmth = 0.85, contrast = 1.05, grain = 0.35, vignette = 1.6, bloom = 0.4 } },
    { "Toxic", "Sickly green air: the world after the fall, heavy and unwell.",
        { saturation = 0.85, warmth = -0.2, tint = -0.6, contrast = 1.12, vignette = 1.5, bloom = 0.5, grain = 0.15 } },
    { "VHS", "A worn home-video tape: soft, warm, colour bleeding at the edges, grain.",
        { contrast = 0.95, saturation = 1.2, warmth = 0.2, fringe = 0.8, grain = 0.45, sharpen = 0, bloom = 0.8, vignette = 1.3 } },
    { "Dusk", "Endless evening: violet shadows, orange highlights, long soft glow.",
        { exposure = -0.1, saturation = 1.1, warmth = 0.45, tint = 0.35, bloom = 1.3, vignette = 1.3, tonemap = 2 } },
    { "Golden", "Late afternoon all day: warm low sunlight, slightly faded colours, cool blue shade. Pairs with Sun shadows in iso.",
        { exposure = 0.08, contrast = 0.94, saturation = 0.86, warmth = 0.5, tint = 0.06, bloom = 0.7, sharpen = 0.25, vignette = 1.15, tonemap = 2 } },
    { "Crisp", "The game's colours, just sharper and clearer: a light touch for every day.",
        { tonemap = 3, sharpen = 0.7, contrast = 1.05, saturation = 1.05, bloom = 0, vignette = 0.3 } },
}

local function lookGet(key, def) return tonumber(str(ccall("setting", "look." .. key))) or def end
local function lookSet(key, v) ccall("setSetting", "look." .. key, v == nil and "" or tostring(v)) end
local function lookSlider(label, key, min, max, step, def, tip)
    return { kind = "slider", label = label, tip = tip, min = min, max = max, step = step, def = def, pid = "s:look." .. key,
        get = function() return lookGet(key, def) end, set = function(v) lookSet(key, v) end }
end
local function applyFlags(p)
    if not (p and p.flags) then return end
    local a = CairnAPI
    if not (a and a.setFlag) then return end
    for k, v in pairs(p.flags) do pcall(a.setFlag, k, v == true) end
end
local function applyLook(values)
    for _, k in ipairs(LOOK_KEYS) do
        local v = values[k[1]]
        lookSet(k[1], (v ~= nil and v ~= k[2]) and v or nil)
    end
end
-- the looks for other scripts (tests, the title screen): CairnLooks.apply("Storybook")
CairnLooks = CairnLooks or {}
CairnLooks.presets = LOOK_PRESETS
function CairnLooks.apply(name)
    for _, p in ipairs(LOOK_PRESETS) do
        if p[1] == name then
            applyLook(p[3])
            applyFlags(p)
            ccall("setSetting", "isoLook", p.game and "game" or p[1])
            return true
        end
    end
    return false
end
local function lookMatches(values)
    for _, k in ipairs(LOOK_KEYS) do
        local want = values[k[1]] or k[2]
        if math.abs(lookGet(k[1], k[2]) - want) > 0.001 then return false end
    end
    return true
end
-- the Look as one line of text, to share: "cairnlook:exposure=0.1,contrast=1.1,..."
local function lookString()
    local t = {}
    for _, k in ipairs(LOOK_KEYS) do
        local v = lookGet(k[1], k[2])
        if math.abs(v - k[2]) > 0.0001 then table.insert(t, k[1] .. "=" .. fmt(v, 0.01)) end
    end
    return "cairnlook:" .. table.concat(t, ",")
end
local function parseLook(text)
    text = str(text):match("cairnlook:([%w%.,=%-]*)")
    if not text then return nil end
    local known, values = {}, {}
    for _, k in ipairs(LOOK_KEYS) do known[k[1]] = true end
    for k, v in text:gmatch("(%w+)=([%d%.%-]+)") do
        if known[k] and tonumber(v) then values[k] = tonumber(v) end
    end
    return values
end

local TONEMAPS = { "Cairn (soft shoulder, filmic contrast)", "Filmic (ACES, deep and punchy)", "Neutral (true colours)" }

local lookRows = rowsOf(function(self, add)
    add({ kind = "banner", tex = "shot_look", caption = "One click changes the whole picture" })
    add(sec("l_presets", "Looks", true))
    local chips = {}
    for _, p in ipairs(LOOK_PRESETS) do
        local function isGame() return str(ccall("setting", "isoLook")) == "" or str(ccall("setting", "isoLook")) == "game" end
        table.insert(chips, { p[1],
            function() if p.game then return isGame() end return not isGame() and lookMatches(p[3]) end,
            function()
                applyLook(p[3])
                applyFlags(p)
                ccall("setSetting", "isoLook", p.game and "game" or p[1])   -- "game" = no finishing at all on the iso view
                toast("Look: " .. p[1] .. ". " .. p[2])
            end })
    end
    add({ kind = "chips", label = "Looks", tip = "One click for a whole look. Change any slider below after; Reset puts Cairn's own look back.", items = chips })
    add({ kind = "wrap", color = C.dim, text = function()
        for _, p in ipairs(LOOK_PRESETS) do if lookMatches(p[3]) then return p[1] .. ": " .. p[2] end end
        return "Your own look. Right-click any slider to put just that one back."
    end })
    add({ kind = "check", label = "Compare: left half of the screen without the Look", def = false,
        tip = "Splits the 3D view down the middle: the left half without any of these settings, the right half with them. Turns itself off when this menu closes.",
        get = function() return str(ccall("setting", "look.compare")) == "true" end,
        set = function(v) ccall("setSetting", "look.compare", v and "true" or "") end })
    add({ kind = "buttons", items = {
        { "Reset the Look", function() applyLook({}); toast("Cairn's own look is back.") end, "Every setting on this tab back to Cairn's default." },
        { "Copy as text", function() copy(lookString()) end, "Copies this look as one line of text to share with friends or keep in a note." },
        { "Paste from clipboard", function()
            local text = ""
            pcall(function() text = Clipboard.getClipboard() end)
            local v = parseLook(text)
            if v then applyLook(v); toast("Look pasted from the clipboard.") else toast("The clipboard has no Cairn look (it starts with cairnlook:).", C.warn) end
        end, "Applies a look someone shared as text (cairnlook:...)." },
    } })

    -- ARF shader packs (the files in Zomboid/shaderpacks): pick one, or none
    add(sec("l_arf", "Shader packs (ARF)", true))
    add(NEW({ kind = "combo", label = "Shader pack", def = 1, pid = "s:arfPack",
        tip = "ARF shader packs from your Zomboid/shaderpacks folder, on top of the Look above. None = off (the fastest).",
        items = function()
            local list = { "None" }
            local ok, packs = pcall(function() return ArfAPI.packs() end)
            if ok and packs then for p in string.gmatch(packs, "[^\n]+") do if p ~= "ARF-Example" then table.insert(list, p) end end end
            return list
        end,
        get = function()
            local ok, sel = pcall(function() return ArfAPI.selectedAny() end)
            sel = ok and sel or ""
            local ok2, packs = pcall(function() return ArfAPI.packs() end)
            local i = 1
            if ok2 and packs and sel ~= "" then
                local k = 1
                for p in string.gmatch(packs, "[^\n]+") do if p ~= "ARF-Example" then k = k + 1; if p == sel then i = k end end end
            end
            return i
        end,
        set = function(i)
            local list = {}
            local ok, packs = pcall(function() return ArfAPI.packs() end)
            if ok and packs then for p in string.gmatch(packs, "[^\n]+") do if p ~= "ARF-Example" then table.insert(list, p) end end end
            pcall(function() ArfAPI.select(i <= 1 and "" or list[i - 1]) end)
        end }))

    add(sec("l_color", "Light and colour", true))
    add(lookSlider("Exposure (EV)", "exposure", -2, 2, 0.05, 0, "Brighter or darker overall, in camera stops, on top of the eyes adjusting."))
    add(lookSlider("Contrast", "contrast", 0.5, 1.6, 0.02, 1, "Deeper shadows and brighter highlights (above 1) or a flatter, softer picture (below 1)."))
    add(lookSlider("Saturation", "saturation", 0, 2, 0.05, 1, "How colourful the world is. 0 = black and white."))
    add(lookSlider("Warmth", "warmth", -1, 1, 0.05, 0, "Colour temperature: cooler blue (left) or warmer orange (right)."))
    add(lookSlider("Tint", "tint", -1, 1, 0.05, 0, "Green (left) or magenta (right), to fine-tune the white balance."))
    add({ kind = "combo", label = "Tone curve", def = 1, pid = "s:look.tonemap",
        tip = "How bright light rolls off to white. Cairn: the default soft shoulder with an S-curve. Filmic (ACES): richer, darker highlights like a film camera. Neutral: keeps the game's colours as they are.",
        items = function() return TONEMAPS end,
        get = function() return clamp(math.floor(lookGet("tonemap", 1) + 0.5), 1, 3) end,
        set = function(i) lookSet("tonemap", i ~= 1 and i or nil) end })

    add(sec("l_lens", "Lens and film", true))
    add(lookSlider("Bloom", "bloom", 0, 2, 0.05, 0.5, "Bright skies, lamps, lit windows and sunlit walls glow softly into what's around them. 0 = off (saves a little GPU time)."))
    add(lookSlider("Sharpening", "sharpen", 0, 1, 0.05, 0.3, "Contrast-adaptive sharpening: brings back fine detail softened by anti-aliasing or a lower render scale, without halos."))
    add(lookSlider("Vignette", "vignette", 0, 2, 0.05, 1, "Darker corners that draw the eye to the middle. 0 = off."))
    add(lookSlider("Film grain", "grain", 0, 1, 0.05, 0, "Moving film grain, mostly in the shadows."))
    add(lookSlider("Lens fringe", "fringe", 0, 1, 0.05, 0, "Chromatic aberration: red and blue edges drift apart toward the corners, like a real lens."))
    add(lookSlider("Sun shafts", "shafts", 0, 1.5, 0.05, 0.4, "God rays: when you look toward the sun (overview, photo mode), light streams past buildings and trees. 0 = off."))
    add(lookSlider("Sunlight in the air", "volumetric", 0, 1.5, 0.05, 0.5, "Sunbeams and shadows you can see in the air, in the iso view too. Needs shadows and ambient occlusion on. 0 = off, and a little faster."))
    add(lookSlider("Ground mist", "mist", 0, 1, 0.05, 0.25, "Soft mist that gathers low to the ground, thicker in fog and rain. Needs ambient occlusion on. 0 = off, and a little faster."))
    add(lookSlider("Depth of field / tilt-shift", "dof", 0, 1, 0.05, 0, "In the 3D iso view: tilt-shift, the top and bottom of the screen soften and the world looks like a model town. In the other views: what's in the middle of the screen is sharp, nearer and further things soften (great in photo mode). 0 = off."))

    add(sec("l_shade", "Shading", false))
    add(lookSlider("Ambient occlusion strength", "aoStrength", 0, 2, 0.05, 1, "How dark the soft contact shadows in corners and under furniture are (Graphics > Ambient occlusion must be on). Bright surfaces bounce light into their own creases, so white walls stay clean."))

    add({ kind = "wrap", color = C.faint, text = function()
        return "The Look applies in Cairn's own look (not where the vanilla look is on) and when no ARF shader pack is running: a shader pack does its own finishing. It costs well under a millisecond on most graphics cards and never rebuilds the 3D world."
    end })
end)

-- ---------------------------------------------------------------- settings profiles

local PROFILE_SLOTS = 3

-- every row with a pid in every tab, by pid
local function profileRows(self)
    local out = {}
    for _, tab in ipairs(ArfSettings.TABS_FOR_TEST or {}) do
        if not tab.toolbar then
            local ok, rows = pcall(tab[2], self)
            if ok and type(rows) == "table" then
                for _, r in ipairs(rows) do
                    if r.pid and r.get and r.set and not out[r.pid] and (r.kind == "check" or r.kind == "slider" or r.kind == "combo") then out[r.pid] = r end
                end
            end
        end
    end
    return out
end

-- "name;when;count;pid=value;pid=value..."
local function profileInfo(n)
    local raw = str(ccall("setting", "ui.profile" .. n))
    if raw == "" then return nil end
    local name, when, count = raw:match("^([^;]*);([^;]*);(%d+);")
    return { name = (name and name ~= "") and name or ("Profile " .. n), when = when or "", count = tonumber(count) or 0, raw = raw }
end

local function saveProfile(self, n)
    local parts = {}
    local count = 0
    for pid, r in pairs(profileRows(self)) do
        local ok, v = pcall(r.get)
        if ok and v ~= nil then
            table.insert(parts, pid .. "=" .. tostring(v))
            count = count + 1
        end
    end
    table.sort(parts)
    local when = ""
    pcall(function() when = os.date("%Y-%m-%d %H:%M") end)
    local name = "Profile " .. n
    ccall("setSetting", "ui.profile" .. n, name .. ";" .. str(when) .. ";" .. count .. ";" .. table.concat(parts, ";"))
    toast("Saved " .. count .. " settings as " .. name .. ".")
end

local function loadProfile(self, n)
    local p = profileInfo(n)
    if not p then toast("Profile " .. n .. " is empty: save one first.", C.warn) return end
    local rows = profileRows(self)
    local done = 0
    for pid, v in p.raw:gmatch("(%a:[^=;]+)=([^;]*)") do
        local r = rows[pid]
        if r then
            local val
            if r.kind == "check" then val = v == "true" else val = tonumber(v) end
            if val ~= nil then
                local ok, cur = pcall(r.get)
                if not ok or cur ~= val then pcall(r.set, val) end
                done = done + 1
            end
        end
    end
    toast("Loaded " .. p.name .. " (" .. done .. " settings).")
    self:dirty()
end

-- ---------------------------------------------------------------- styles: three ways to play, one click each

-- menu pictures (real game screenshots, and 16x16 pixel icons: cairn-build/blender/menu/pixel/make_menu_art.py)
local UITEX = {}
local function uiTex(name)
    if UITEX[name] == nil then UITEX[name] = getTexture("media/textures/cairn/ui/" .. name .. ".png") or false end
    return UITEX[name] or nil
end

local FX_ALL = { "xFxVignette", "xFxGrain", "xFxChroma", "xFxFisheye", "xFxTiltShift", "xFxLetterbox", "xFxHeatHaze",
    "xFxVibrance", "xFxSharpen", "xFxGlow", "xFxNoir", "xFxSepia", "xFxPosterize", "xFxInk", "xFxPixelate", "xFxScanlines",
    "xFxNightVision", "xFxThermal", "xFxLowHealth", "xFxDanger" }

local STYLES = {
    { id = "vanilla", name = "Vanilla+", icon = "px_vanilla", shot = "shot_vanilla",
      line = "The game you know, in 3D",
      tip = "Project Zomboid's own colours and roof pictures, nothing painted over them. Added only what the 2D game can't show: doors that swing, soft shade where walls meet the ground, shadows under people and cars. Menus in the game's own window style.",
      apply = function()
          CairnLooks.apply("Game")
          for _, id in ipairs(FX_ALL) do xset(id, false) end
          xset("engineRoofs", true); xset("roofPlan", true); cset("roofRemaster", false)
          xset("doorSwing", true); xset("isoBlobs", true); xset("bakedAo", true)
          xset("isoShadows", false); xset("isoLowSun", false); xset("xHills", false)
          return "zomboid"
      end },
    { id = "cairn", name = "Cairn", icon = "px_cairn", shot = "shot_cairn",
      line = "The full 3D engine",
      tip = "Cairn's full picture: sun shadows, contact shade, the engine's shingled roofs with ridge caps and chimneys, swinging doors and Cairn's own colour finish. Costs the most; Cairn steps down by itself if your PC struggles.",
      apply = function()
          CairnLooks.apply("Cairn")
          for _, id in ipairs(FX_ALL) do xset(id, false) end
          xset("engineRoofs", true); xset("roofPlan", true); cset("roofRemaster", true)
          xset("doorSwing", true); xset("isoBlobs", true); xset("bakedAo", true); xset("isoShadows", true)
          return "cairn"
      end },
    { id = "zomboid", name = "Zomboid feel", icon = "px_zomboid", shot = "shot_zomboid",
      line = "Bleak, grim, dangerous",
      tip = "A survivor's screen: the washed-out Bleak look, sun shadows, a vignette and film grain, the screen edges pulse red when you are badly hurt and darken when zombies close in. Menus in the game's own window style.",
      apply = function()
          CairnLooks.apply("Bleak")
          for _, id in ipairs(FX_ALL) do xset(id, false) end
          for _, id in ipairs({ "xFxVignette", "xFxGrain", "xFxLowHealth", "xFxDanger" }) do xset(id, true) end
          xset("doorSwing", true); xset("isoBlobs", true); xset("bakedAo", true); xset("isoShadows", true)
          return "zomboid"
      end },
}

-- every setting, as it was before the last style was picked (the same text a settings profile keeps)
local function snapshotRaw(self)
    local parts, count = {}, 0
    for pid, r in pairs(profileRows(self)) do
        local ok, v = pcall(r.get)
        if ok and v ~= nil then table.insert(parts, pid .. "=" .. tostring(v)); count = count + 1 end
    end
    table.sort(parts)
    return "Before;;" .. count .. ";" .. table.concat(parts, ";"), count
end
local function restoreRaw(self, raw)
    local rows, done = profileRows(self), 0
    for pid, v in raw:gmatch("(%a:[^=;]+)=([^;]*)") do
        local r = rows[pid]
        if r then
            local val
            if r.kind == "check" then val = v == "true" else val = tonumber(v) end
            if val ~= nil then
                local ok, cur = pcall(r.get)
                if not ok or cur ~= val then pcall(r.set, val) end
                done = done + 1
            end
        end
    end
    return done
end

-- the switches the styles change that live outside the menu's rows: kept beside the snapshot
local STYLE_FLAGS = { "engineRoofs", "roofPlan", "doorSwing", "isoBlobs", "bakedAo", "isoShadows", "isoLowSun", "xHills" }
local function snapshotExtra()
    local parts = { "look=" .. str(ccall("setting", "isoLook")), "theme=" .. themeId,
        "roofRemaster=" .. tostring(cget("roofRemaster", true) == true) }
    for _, id in ipairs(FX_ALL) do table.insert(parts, id .. "=" .. tostring(xget(id, false))) end
    for _, id in ipairs(STYLE_FLAGS) do table.insert(parts, id .. "=" .. tostring(xget(id, false))) end
    return table.concat(parts, ";")
end
local function restoreExtra(raw)
    local v = {}
    for k, val in raw:gmatch("([%w]+)=([^;]*)") do v[k] = val end
    -- the look first (it sets its own sliders), then the switches
    local look = v.look or ""
    if look == "game" or look == "" then CairnLooks.apply("Game") else CairnLooks.apply(look) end
    if v.theme and v.theme ~= "" then applyTheme(v.theme); ccall("setSetting", "ui.theme", v.theme) end
    if v.roofRemaster then cset("roofRemaster", v.roofRemaster == "true") end
    for _, id in ipairs(FX_ALL) do if v[id] then xset(id, v[id] == "true") end end
    for _, id in ipairs(STYLE_FLAGS) do if v[id] then xset(id, v[id] == "true") end end
end

local function applyStyle(self, st)
    local raw = snapshotRaw(self)
    ccall("setSetting", "ui.beforeStyle", raw)
    ccall("setSetting", "ui.beforeStyleX", snapshotExtra())
    local ok, theme = pcall(st.apply)
    if ok and theme then applyTheme(theme); ccall("setSetting", "ui.theme", theme) end
    ccall("setSetting", "ui.style", st.id)
    self:dirty()
    toast(st.name .. " on. Undo puts every setting back the way it was.")
end
local function undoStyle(self)
    local raw = str(ccall("setting", "ui.beforeStyle"))
    if raw == "" then toast("Nothing to undo: no style was picked yet.", C.warn) return end
    local extra = str(ccall("setting", "ui.beforeStyleX"))
    if extra ~= "" then restoreExtra(extra) end
    local done = restoreRaw(self, raw)
    ccall("setSetting", "ui.beforeStyle", "")
    ccall("setSetting", "ui.beforeStyleX", "")
    ccall("setSetting", "ui.style", "")
    self:dirty()
    toast("Back the way it was (" .. done .. " settings).")
end

-- console and tests: ArfSettings.style("vanilla"), ArfSettings.undoStyle() (the menu must be open)
function ArfSettings.style(id)
    local w = ArfSettings.instance
    if not w then return "open the menu first" end
    for _, st in ipairs(STYLES) do if st.id == id then applyStyle(w, st) return st.name end end
    return "no such style"
end
function ArfSettings.undoStyle()
    if ArfSettings.instance then undoStyle(ArfSettings.instance) return "undone" end
    return "open the menu first"
end

local function menuStyleSection(self, add)
    add(sec("h_style", "Menu style", false))
    add({ kind = "combo", label = "Theme", def = 1, pid = "s:ui.theme",
        tip = "The colours of this menu. Ember is the new default; Classic is the menu as it was.",
        items = function() local t = {} for _, th in ipairs(THEMES) do table.insert(t, th.name) end return t end,
        get = function() for i, th in ipairs(THEMES) do if th.id == themeId then return i end end return 1 end,
        set = function(i) local th = THEMES[i] or THEMES[1]; applyTheme(th.id); ccall("setSetting", "ui.theme", th.id); self:dirty() end })
    add({ kind = "check", label = "Menu animation", def = true, pid = "s:ui.anim",
        tip = "The menu slides up and fades in, fades out when you close it, and each tab fades in.",
        get = function() return str(ccall("setting", "ui.anim")) ~= "0" end,
        set = function(v) ccall("setSetting", "ui.anim", v and "1" or "0") end })
    add({ kind = "check", label = "Menu sounds", def = true, pid = "s:ui.sounds",
        tip = "The game's own click when you open, close and use the menu.",
        get = function() return str(ccall("setting", "ui.sounds")) ~= "0" end,
        set = function(v) ccall("setSetting", "ui.sounds", v and "1" or "0") end })
    add({ kind = "slider", label = "Menu opacity", min = 0.6, max = 1, step = 0.05, def = 1, pid = "s:ui.opacity",
        tip = "See the game through the menu while you change things.",
        get = function() return menuOpacity end,
        set = function(v) menuOpacity = clamp(v, 0.6, 1); ccall("setSetting", "ui.opacity", tostring(menuOpacity)) end })
    add({ kind = "combo", label = "Text size", def = 1, pid = "s:ui.font",
        tip = "Larger text for big or high-resolution screens.",
        items = function() local t = {} for _, f in ipairs(FONT_SIZES) do table.insert(t, f[1]) end return t end,
        get = function() return clamp(tonumber(str(ccall("setting", "ui.font"))) or 1, 1, #FONT_SIZES) end,
        set = function(i) ccall("setSetting", "ui.font", tostring(i)); FONT = FONT_SIZES[i][2] or FONT; self:dirty() end })
end

local function profileSection(self, add)
    add(sec("h_profiles", "Settings profiles", false))
    add({ kind = "wrap", color = C.dim, text = function()
        return "Keep up to three sets of every Cairn setting (graphics, world, camera, Look...) and switch between them in one click: one for playing, one for screenshots, one for a slow laptop."
    end })
    for n = 1, PROFILE_SLOTS do
        add({ kind = "buttons", items = {
            { "Load " .. n, function() loadProfile(self, n) end, "Put every setting back the way profile " .. n .. " saved it." },
            { "Save " .. n, function() saveProfile(self, n); self:dirty() end, "Save every setting as it is now into profile " .. n .. " (replaces what was there)." },
            { "Clear " .. n, function() ccall("setSetting", "ui.profile" .. n, ""); toast("Profile " .. n .. " cleared."); self:dirty() end, "Empty profile " .. n .. "." },
        } })
        add({ kind = "text", color = C.faint, text = function()
            local p = profileInfo(n)
            if not p then return "   Profile " .. n .. ": empty" end
            return "   " .. p.name .. ": " .. p.count .. " settings" .. (p.when ~= "" and (", saved " .. p.when) or "")
        end })
    end
end

local homeRows = rowsOf(function(self, add)
    add({ kind = "hero" })
    add(sec("h_styles", "How it looks", true))
    add({ kind = "styles" })
    add({ kind = "actions", items = {
        { "px_photo", "Photo mode", "Ctrl+F7", function() startPhoto() end, "The game pauses, the HUD hides, and a free camera orbits, zooms and flies for screenshots." },
        { "px_turn", "Square view", "Backspace", function() if CairnAPI and CairnAPI.resetTurn then CairnAPI.resetTurn(0) end; toast("View turned back to the game's angle.") end, "Turns the 3D iso view back to the game's own angle ([ and ] turn it)." },
        { "px_keys", "Key card", "", function() if Cairn_keyTips then Cairn_keyTips() end end, "Shows the card with Cairn's keys again." },
        { "px_note", "Report a fix", "Ctrl+F9", function()
            if ArfSettings and ArfSettings.toggle then pcall(ArfSettings.toggle) end   -- close this menu first: it shouldn't be in the picture
            if CairnTickets then CairnTickets.open() end
        end, "Takes a screenshot, lets you draw around what needs work and type what to fix. Saved in Zomboid/cairn/tickets." },
        { "px_undo", "Undo style", "", function() undoStyle(self) end, "Puts every setting back the way it was before you last picked a style." },
    } })
    newsRows(add)
    add(sec("h_views", "Views", false))
    add({ kind = "buttons", items = {
        { "3D iso", function() if CairnAPI then CairnAPI.setMode("iso") end end, "The main view: 3D from the game's isometric angle. F7 goes 3D iso, off." },
        { "Game's own view", function() if CairnAPI then CairnAPI.setMode("off") end end, "The game's 2D view, as if Cairn were not there. F7 brings 3D back." },
        { "Support the creator  (YouTube)", function() if CairnSupport then CairnSupport.open() end end, "Opens AtomicHD's YouTube channel, @AtomicHD. Subscribing and watching helps keep Cairn360 going." },
    } })
    add(sec("h_quick", "Quick settings", true))
    add(lookRow(self))
    add(perfModeRow(self))
    add(ccheck("Start in Isometric 3D", "startOverview", true, "Every game starts in 3D Iso view. Off: the game's own view until you press F7 (F7: 3D iso, off)."))
    add(ccheck("Show the view's name when it changes", "viewToast", true, "\"3D Iso\" or \"3D off\" for a moment when you press F7."))
    add(ccheck("FPS counter", "showFps", false, "A small frame-rate counter in the corner while the 3D view is on."))
    add(sec("h_go", "Where things are", true))
    add({ kind = "buttons", items = {
        { "Performance & memory", function() goTab(self, "Performance & memory") end, "Your PC, the performance mode, live memory use, the game's memory limit, and the switches that make Cairn lighter." },
        { "Graphics", function() goTab(self, "Graphics") end, "Shadows, anti-aliasing, weather, lights and the sky." },
        { "Look", function() goTab(self, "Look") end, "Exposure, colour, bloom, sharpening, film grain and one-click looks." },
        { "Photo mode", function() goTab(self, "Photo mode") end, "Free camera, Be there, how far you see." },
        { "Packs", function() goTab(self, "Packs") end, "Texture packs, seasons and model packs." },
    } })
    add({ kind = "wrap", color = C.faint, text = function() return "Or type in the search box on the left: it finds any setting in any tab. Right-click a setting to put it back to its default; a dot marks the ones you changed." end })
    profileSection(self, add)
    menuStyleSection(self, add)
    add(sec("h_keys", "Keys", false))
    add({ kind = "text", color = C.dim, text = function() return "F7 tap = next view (3D iso, off)    hold F7 / Shift+F7 = this menu    Ctrl+F7 = photo mode" end })
    add({ kind = "text", color = C.dim, text = function() return "F8 = next shader pack    F6 = hide sprites without a model" end })
    add({ kind = "text", color = C.dim, text = function() return "[ and ] = turn the iso view    Backspace = reset it    hold Left Alt = free cursor" end })
    add({ kind = "buttons", items = {
        { "Show the key card", function() if Cairn_keyTips then Cairn_keyTips() end end, "Show the card with Cairn's keys again." },
        { "Next shader pack  (F8)", function() local r = call("cycle"); if r then toast("Shader pack: " .. tostring(r)) end end, "Next ARF shader pack. Shader packs start off. More in the Shaders tab." },
    } })
end)

local gfxRows = rowsOf(function(self, add)
    add({ kind = "banner", tex = "shot_graphics", caption = "Light, shadow, weather and sky" })
    add(sec("g_iso", "Iso look", true))
    add({ kind = "wrap", color = C.dim, text = function()
        local t = CairnOptions and CairnOptions.currentTier and CairnOptions.currentTier()
        local names = CairnOptions and CairnOptions.TIER_NAMES
        local mode = (t and names and names[t]) and (names[t] .. " mode") or "your mode"
        return "Switched on for you when your PC can carry them (" .. mode .. "): contact shadows and curbs from Balanced, sun shadows from High. Anything you change here stays as you set it."
    end })
    add({ kind = "text", color = C.accent, text = function() return "Light and shade" end })
    add(NEW(xcheck("Sun shadows in iso", "isoShadows", false, "Soft sun shadows on the game's own look: one shadow map fitted to what the iso camera sees, redrawn only when the sun moves or the world rebuilds. Slightly cool in the shade. Costs the most of these; on from High mode.")))
    add(NEW(xcheck("Long low sun", "isoLowSun", false, "The sun stays low all day, so shadows stay long and golden. Best with Sun shadows in iso and the Golden look. A style choice: never switched on for you.")))
    add(NEW(xcheck("Contact shadows (baked)", "bakedAo", false, "Soft darkening where walls, fences and door frames meet the ground, worked out once when the world is built: no cost per frame.")))
    add(NEW(xcheck("Shadows under cars and people", "isoBlobs", true, "A soft shadow patch under cars, people and zombies, and a short cast shadow in sunshine, so they sit on the ground instead of floating. One small patch each.")))
    add({ kind = "text", color = C.accent, text = function() return "Roofs and streets" end })
    add(NEW(xcheck("Vanilla roofs in 3D", "isoGameRoofs", true, "The game's own roofs in 3D: solid, with the game's low pitch and gable ends, wearing each building's own roof pictures. Flat roofs stay flat with their vents. Off: Cairn's steeper roofs.")))
    add(NEW(xcheck("Doors that swing", "doorSwing", true, "Doors turn on their hinges when they are opened or shut, instead of snapping between the closed and open picture.")))
    add(NEW(xcheck("Cairn360 engine roofs", "engineRoofs", true, "The roofs of the Cairn360 engine: the game's low pitch, every slope wearing the building's own roof picture, gable ends. Off: the bolder tiled roofs (and the switch below them in Experiments).")))
    add(NEW(ccheck("Engine roof detail", "roofRemaster", true, "The Cairn360 engine's roofs: shingle rows down every slope, raised ridge and hip caps, valley flashing and brick chimneys. Off: smooth roof pictures only.")))
    add(NEW(xcheck("Roofs follow the game's roof plan", "roofPlan", true, "Ridges, slopes, valleys and gable ends are read from where the game's own roof tiles sit, so each roof has the same shape as in the game. Off: the shape is worked out from the floor plan (smoother, but ridges can run the other way).")))
    add(NEW(xcheck("Curbs", "curbs", false, "Roads and car parks sit about 12 cm below the grass and sidewalks beside them, with a concrete curb face along the edge. Cars and people on the road sit on it.")))
    add({ kind = "buttons", items = {
        { "Pick for my PC", function()
            local o = CairnOptions
            local t = o and o.currentTier and o.currentTier()
            if not (o and o.applyIsoExtras and t) then toast("Cairn is still checking this PC - try again in a moment.") return end
            pcall(o.applyIsoExtras, t)
            toast("Iso look set for " .. tostring(o.TIER_NAMES and o.TIER_NAMES[t] or "this") .. " mode.")
        end, "Switch on the iso extras this PC's mode can carry (turns nothing off)." },
    } })
    add(sec("c_look", "Look", true))
    add(lookRow(self))
    add({ kind = "wrap", color = C.dim, text = function()
        local v = str(ccall("setting", "vanillaLook"))
        if v == "off" then return "Cairn's own look: the settings below all apply." end
        return "Where the vanilla look is on, the game's own light and colours are used and the effects below (shadows, occlusion, cinematic colour, night light pools, surface detail) are off there; they apply in the other views."
    end })

    add(sec("c_quality", "Image quality", true))
    add(ccombo("Quality preset", "gfxQuality", (CairnOptions and CairnOptions.QUALITY_LABELS) or { "Low", "Medium", "High", "Ultra" }, 3,
        "Low: no sun shadows or ambient occlusion (weaker PCs). Medium: soft shadows and occlusion. High: sharper, longer shadows, more lamps. Ultra: the biggest shadow map and 8x anti-aliasing. The switches below turn single effects off on any preset."))
    add(ccheck("Sun shadows", "shadows", true, "Buildings, trees, fences and furniture cast shadows that move with the time of day."))
    add(ccheck("Ambient occlusion", "ambientOcclusion", true, "Soft darkening where walls meet floors, in corners and under furniture."))
    add(ccheck("Anti-aliasing", "antiAliasing", true, "Smooth edges, and smooth cut-outs on wire fences, power lines, leaves and railings so they don't shimmer."))
    add(ccheck("Steady distant textures", "textureFilter", true, "Distant floors, walls and roofs don't sparkle. No extra video memory."))
    add(ccheck("Cinematic colour and exposure", "cinematicColor", true, "Eyes adjust gently between bright outdoors and dim rooms, filmic contrast, a light vignette."))
    add(ccheck("Night lights", "nightLights", true, "Street lamps, lamps and ceiling lights cast pools of light; lit windows glow at night."))
    add(ccheck("Surface detail", "surfaceDetail", true, "Fine grit and weathering on ground, walls and roofs up close."))

    add(sec("c_weather", "Weather and lights", true))
    add(ccheck("Rain and snow in 3D", "weather3d", true, "Rain and snow fall in 3D (never indoors), wet roofs and streets with puddles, snow settling on roofs and tops. Every view and every turn, the vanilla look too."))
    add(xcheck("No fog of war", "noFogOfWar", true, "The game darkens everything your character can't see and leaves rooms you never saw black. Turned round in 3D, those dark patches show and jump about as you look around. On: everything keeps its real light (daylight, night, lamps)."))
    add(xcheck("Realistic water", "water3d", true, "Rivers, lakes and ponds move with waves, mirror the sky, sparkle in the sun, reflect lamps at night and ripple in the rain. Every view and every turn."))
    add(xcheck("Autumn leaves in the wind", "autumnLeaves", true, "From September to November, red, orange and gold leaves tumble through the air, more of them the windier it is. Never indoors."))
    add(nslider("Autumn leaves amount", "leafAmount", 0, 2, 0.1, 1, "How many leaves blow about (1 = normal)."))
    add(cslider("Rain and snow amount (drops)", "rainParticles", 0, 8000, 500, 5000, "Drops or flakes at full rain. Fewer = lighter on the graphics card."))
    add(ccheck("Flashlight and headlight beams", "lightCones", true, "Flashlights, headlights, tail and brake lights and police light bars light the 3D world in their real shape at night."))

    add(sec("c_sky", "Sky and screen", false))
    add(ccombo("Skybox", "skybox", function() return CairnOptions and CairnOptions.skyLabels and CairnOptions.skyLabels() or { "Automatic" } end, 1,
        "AtomicHD's painted skies behind the 3D world (overview and photo mode)."))
    add(ccombo("Found footage filter", "footage", (CairnOptions and CairnOptions.FOOTAGE_LABELS) or { "Off", "Light", "Heavy" }, 1,
        "Camcorder look over the whole screen: grain, scanlines, REC and date."))

end)

local worldRows = rowsOf(function(self, add)
    add({ kind = "banner", tex = "shot_world", caption = "Knox County, built in 3D from your own game" })
    add(sec("c_world", "3D world", true))
    add(cslider("3D world radius (tiles)", "viewRadius", 12, 160, 2, 22, "Full-detail 3D world around you, up to 160 tiles. Larger looks further but costs FPS when it rebuilds. Past 40 is heavy: more video memory, and slower rebuilds as you walk; past 80 is for a strong PC or photo mode. Past about 70 it needs a bigger loaded area (FarSight, Experimental tab). In photo mode the distant LOD world starts where it ends."))
    add({ kind = "wrap", color = C.season, text = function()
        local want = tonumber(cget("viewRadius", 22)) or 22
        local s = split(str(ccall("radiusInfo")), "|")
        local now, loaded = tonumber(s[1]) or want, tonumber(s[2]) or 0
        if want > 40 and now < want and loaded > 0 then
            return "Using " .. now .. " tiles: the game only has " .. loaded .. " tiles loaded around you. A bigger loaded area (FarSight, Experimental tab) lets it reach " .. want .. "."
        elseif want > 40 then
            return "Heavy: " .. want .. " tiles is about " .. math.floor((want * want) / (22 * 22) + 0.5) .. "x the 3D world of the default 22. Lower it if the game stutters or runs short of video memory."
        end
        return ""
    end })
    add(ccheck("3D signs", "signs3d", true, "Shop and street signs, billboards and adverts as solid boards with the game's sign art."))
    add(ccheck("3D chain-link fences", "fences3d", true, "Posts, a top rail and see-through wire mesh."))
    add(xcheck("Buildings wear their front wall all round", "matchWalls", true, "In the game's own view you only ever see the front (south and east) walls of a building, so maps often give the back walls other art. Turn the view with [ and ] and those backs show. On: every outside wall of a building wears the art of its front walls (plain walls, window walls and door walls each their own)."))
    add(ccheck("Whole 3D roofs", "roofs3d", true, "Pitched roofs built over each house's floor plan, in every view - the 3D iso view and the vanilla look too. They disappear when you go inside."))
    add(xcheck("Game roof tiles on 3D roofs", "gameRoofArt", true, "The 3D roofs wear the game's own roof tiles, the right way up on every slope. Off = Cairn's own shingles in the roof's colour."))
    add(xcheck("Add-on roofs (Vanilla Roofs)", "addonRoofs", true, "With the Cairn360 Vanilla Roofs add-on: the game's own roofs in real 3D - its roof art, slopes and gables - in the vanilla look and Cairn's own look. They still disappear when you go inside. Without the add-on this does nothing."))
    add({ kind = "text", color = C.dim, text = function()
        local s = str(ccall("roofStyle"))
        return s ~= "" and ("Roof add-on installed: " .. s) or "Roof add-on: not installed"
    end })
    add(ccheck("Detailed roofs", "roofDetail", false, "Cross gables, fascias, soffits, gutters and downpipes. Off = simple roofs like the game's."))
    add(ccheck("Remastered roofs", "roofRemaster", true, "Shingle rows that step down every slope, raised caps on ridges and hips, metal flashing in the valleys and brick chimneys on bigger houses. Off = smooth roofs."))
    add(ccheck("Light roofs", "roofLight", false, "Just the 3D roof surface and gable ends, nothing added. The lightest roofs; overrides Detailed and Remastered."))
    add(ccheck("3D window and door frames", "frames3d", true, "Painted frames with sills, mullions and heads."))
    add(ccheck("Game models in 3D", "gameModels", true, "Characters, zombies, animals and cars are the game's own 3D models."))
    add(ccheck("Items on the ground in 3D", "items3d", true, "Dropped items near you with the game's item models."))
    add(ccheck("Fit plain objects to their picture", "fitBoxes", true, "Objects with no 3D model get a shape fitted to their sprite instead of a tile-sized block. Same look in iso."))
    add(xcheck("Carve objects from their picture", "carveShapes", true, "Every object with no 3D model gets a real shape carved out of its own picture: tables keep their legs, lamps are a pole and a shade, chairs have the gap under the seat. Flat roof pieces become level roof slabs at their height, and overhead cables become thin wires. Same look in iso, its real outline from every other side."))
    add(xcheck("Objects wear their art all round", "xArtShapes", true, "Objects with no 3D model get a shape in two parts where their picture has them (a post and its sign, a stand and its top), and their backs show their picture the right way round instead of a smear. Same look in the iso view."))
    add(xcheck("Detailed 3D shapes", "fineMeshes", true, "Near you (20 tiles; 40 in photo mode), furniture and objects get bevelled edges that catch the light and rounder round parts. Further away the plain shapes are used. Off = plain shapes everywhere (lighter on old graphics cards)."))
    add(xcheck("Full tree crowns", "treeCrowns", true, "In overview and photo mode, trees near you get a full crown: four upright planes and leaf layers across the top, so they look round from every side and full from above. The iso view keeps the game's own tree pictures."))

    add(sec("c_foliage", "Foliage and floors", false))
    add(ccheck("3D bushes", "bushes3d", true, "Bushes and hedges as upright leaf cards; the season picks the colours."))
    add(ccheck("3D grass", "grass3d", true, "Grass tufts as upright cards."))
    add(ccheck("3D foliage in the iso view too", "cardsIso", true, "Foliage cards (and their texture-pack looks) in the 3D iso view as well. Off = the game's flat plant pictures in iso."))
    add(ccheck("Hi-res rugs", "rugs3d", true, "Rugs and carpets with AtomicHD's top-down rug pictures."))

    add(sec("c_iso", "Iso view", false))
    add(ccheck("Cut away walls", "isoCutaway", true, "Lowers only the walls between you and the camera, and indoors the walls of your building."))
    add(ccheck("Turn in 45 degree steps", "isoStep45", false, "[ and ] turn the iso view 90 degrees a press, or 45 with this on. Backspace resets it."))
    add(xcheck("Steady picture (no shimmer)", "isoPixelSnap", true, "The iso view moves in whole pixels, like the game's own: railings, wires, leaves and tile edges stay still instead of shimmering as the camera follows you."))
    add(ccheck("Shader packs in iso too", "arfIso", true, "Run the ARF shader pack in the 3D iso view as well as the perspective views."))

    add(sec("c_adv", "Advanced", false))
    add(ccheck("Smooth distant textures", "smoothMips", false, "Off by default. Less sparkle on distant floors and walls, but on some graphics cards trees, kerbs and walls show scrambled bits of other game art. Turn it back off if you see that."))
    add(sec("w_exp", "Experiments", true))
    add(NEW(xcheck("Hills (visual only)", "xHills", false, "Rolling hills, ridges and the odd big peak in the 3D view; towns, roads and water stay level. Visual only: the game underneath stays flat, so shots, line of sight and cars follow flat ground.")))
    add(NEW(cflagSlider("Hill height (metres)", "hillsTall", 3, 90, 1, 32, "How tall an ordinary high ridge is; big peaks go higher.")))

    add(sec("c_odin", "Cairn Odin renderer", false))
    add({ kind = "wrap", color = C.warn, text = function()
        if xget("odinCrashed", false) then
            return "The game did not close normally last time while the Odin renderer was on, so Cairn switched it off to be safe. Turn it back on below if that was not Cairn."
        end
        return ""
    end })
    add({ kind = "buttons", items = {
        { "Turn Odin back on", function() xset("odinCrashed", false); xset("odin", true); toast("Odin renderer on: it starts with the next game.") end,
          "Clears the crash notice and switches the Odin renderer on again." },
    } })
    add(NEW(xcheck("Odin renderer", "odin", true,
        "Cairn's fast native renderer (cairn_gl.dll, Windows): the 3D world, far zombies, crowds and roofs are drawn in Odin on the game's own OpenGL. Off: everything is drawn the old way. Takes effect in the next game.")))
    add(NEW(xcheck("World drawn by Odin", "nativeWorld", true, "The 3D world's culling and drawing done natively: about twice as fast as before.")))
    add(NEW(xcheck("Far zombies drawn by Odin", "nativeZombies", true,
        "Zombies away from you that are not hunting are drawn by Odin with clothes, hair and hats, and skip the game's own model. Near and hunting ones keep the game's model, attacks and blood.")))
    add(NEW(xcheck("Skip far zombies' animation", "zombieAnimSkip", true, "Odin-drawn zombies don't need the game's skeleton animation: big hordes cost much less CPU. They still move and wake as usual.")))
    add(NEW(xcheck("All zombies by Odin", "odinZombiesAll", false, "Every zombie drawn by Odin, the near ones too (fastest; near zombies walk instead of playing their attack animations).")))
    add(NEW(xcheck("Rebuild only what changed (experimental)", "chunkPatch", false, "When something changes in the world, only those chunks are built again instead of the whole 3D area.")))
    add(NEW(xcheck("Light without rebuilds (experimental)", "lightGrid", false, "Day, night and lamps change the light on the 3D world without building it again.")))
    add(NEW({ kind = "check", label = "Game roof pictures instead of tiled roofs", def = false, pid = "s:roofLook",
        tip = "On: roofs wear the game's own roof pictures, one to one with the iso view. Off (default): pitched roofs to a ridge with bold roof tiles, and flat roofs with a parapet and AC units.",
        get = function() return str(ccall("setting", "roofLook")) == "game" end,
        set = function(v) ccall("setSetting", "roofLook", v and "game" or "pitched") end }))
    add(sec("c_horde", "Zombie horde", false))
    add(NEW(cflagSlider("Odin horde (zombies drawn around you)", "odinHorde", 0, 100000, 1000, 0,
        "A crowd of walking zombies drawn by Cairn's Odin renderer around you, up to 100,000 at almost no FPS cost. They are scenery: they don't hunt, bite or block you. 0 = off.")))
    add(NEW(xcheck("Horde walks toward you", "odinHordeWalk", true,
        "Only the synthetic Odin horde walks toward you and turns to face you as it comes. Real zombies and their own behaviour are unchanged.")))
    add(NEW(xcheck("Fit horde on screen", "odinHordeFit", true,
        "Only the synthetic Odin horde: packs the whole crowd into the visible ground area so it fits on screen. Off keeps the old spiral, capped by the 3D view radius.")))
    add(NEW(cflagSlider("Real zombies to spawn", "hordeSpawnCount", 100, 100000, 100, 1000,
        "How many of the game's real zombies the button below adds around you. Real zombies think and hunt like any other: past a few thousand the game itself slows down a lot, whatever draws them.")))
    add({ kind = "buttons", items = {
        { "Spawn real zombies", function()
            local n = tonumber(str(ccall("setting", "hordeSpawnCount"))) or 1000
            CairnHorde.spawn(n)
            toast("Spawning " .. n .. " zombies around you.")
        end, "Adds that many real zombies in a ring 10-60 tiles around you, a few hundred per frame." },
        { "Stop spawning", function() CairnHorde.stop(); toast("Spawning stopped.") end, "Stops a spawn still in progress." },
    } })
end)

local cameraRows = rowsOf(function(self, add)
    add(sec("camera", "Field of view", true))
    add({ kind = "buttons", items = {
        { "Next view", function() if CairnAPI then CairnAPI.cycle() end end, "Same as a tap on F7." },
        { "Experimental views", function() goTab(self, "Experimental") end, "First person 3D view (Experimental tab)." },
    } })
    add(slider("Field of view", "fov", 60, 110, 1, 78, "Experimental views and photo mode. The 3D iso view keeps the game's own framing."))

    add(sec("c_fp", "Mouse look", false))
    add(NEW(xcheck("Adaptive rebuild (fewer hitches)", "adaptiveRebuild", true, "Gives the 3D world rebuild less time in frames that are already slow.")))
    add(ccheck("Invert mouse up/down", "invertMouse", false, ""))
    add(cslider("Game model height adjust", "modelHeight", -0.5, 0.5, 0.02, 0, "Raise (+) or lower (-) characters, zombies and cars if they float or sink."))

    add(sec("c_compass", "Compass", false))
    add(ccheck("Show compass", "compass", true, "A small compass that turns with the camera. N is red."))
    add(ccombo("Corner", "compassCorner", { "Top right", "Top left" }, 1, ""))
    add(cslider("Size", "compassSize", 0.5, 2, 0.1, 1, ""))

    add(sec("hud", "Screen", false))
    add(check("Show the Shaders button", "showButton", "The small button at the top of the screen that opens this window."))
    add(check("Show FPS and GPU time in the Shaders tab", "showPerf", ""))
end)

-- ---------------------------------------------------------------- Performance & memory tab

local function setLimit(self, mb)
    local why = str(ccall("setMemoryLimit", mb))
    if why == "" then
        toast("The game may now use up to " .. gb(mb) .. " of RAM, from the next time you start it. A backup of the old setting was kept.")
    else
        toast("Couldn't change the memory limit: " .. why .. ".", C.warn)
    end
    memCache = nil
    self:dirty()
end

local perfRows = rowsOf(function(self, add)
    add(sec("f_pc", "Your PC", true))
    add({ kind = "pc" })
    add(perfModeRow(self))
    add({ kind = "buttons", items = {
        { "Use recommended", function()
            if CairnOptions and CairnOptions.applyRecommended and CairnOptions.applyRecommended(true) then
                local info = CairnOptions.pcInfo()
                toast((info and info.name or "Recommended") .. " mode applied.")
            else
                toast("Still reading the graphics card - enter a 3D view (F7) and try again.", C.warn)
            end
            self:dirty()
        end, "Apply the performance mode recommended for this PC." },
        { "Scan system", function()
            if CairnAPI and CairnAPI.rescanPc then CairnAPI.rescanPc() end
            toast("Scanning the graphics card, video memory, CPU and RAM...")
            self:dirty()
        end, "Read the graphics card, video memory, CPU and RAM again (the result shows above). Then press Use recommended." },
    } })

    -- ------------------------------------------------ Frame rate boost (Sodium-style switches, all in one place)
    add(sec("f_boost", "Frame rate boost", true))
    add({ kind = "text", color = C.good, text = function()
        local fps, ms = tonumber(ccall("fps")) or 0, tonumber(ccall("frameMs")) or 0
        if fps <= 0 then return "Enter a 3D view (F7) to see your frame rate here." end
        return string.format("Now: %d FPS  (%.1f ms a frame)", fps, ms)
    end })
    add({ kind = "wrap", color = C.dim, text = "One click sets every switch below. Each one also works on its own; hover for what it does." })
    add({ kind = "buttons", items = {
        { "Max frame rate", function()
            for _, id in ipairs({ "cpuSaver", "idleLightOnly", "adaptiveRebuild", "calmRebuild", "isoRoomOcclusion",
                    "chunkCulling", "fastDraw", "mergeCeilings", "dropWorldCopy" }) do xset(id, true) end
            for _, id in ipairs({ "isoShadows", "fineMeshes", "xHills" }) do xset(id, false) end
            ccall("setSetting", "rebuildBudgetMs", "2")
            ccall("setSetting", "rebuildStepOutdoor", "12")
            toast("Max frame rate: every boost on, sun shadows and fine shapes off.")
            self:dirty()
        end, "Turns on every boost below, turns off the costly extras (iso sun shadows, detailed shapes, hills) and gives the world rebuild the smallest slice of each frame." },
        { "Balanced", function()
            for _, id in ipairs({ "idleLightOnly", "adaptiveRebuild", "calmRebuild", "isoRoomOcclusion", "chunkCulling",
                    "fastDraw", "mergeCeilings", "dropWorldCopy", "fineMeshes" }) do xset(id, true) end
            ccall("setSetting", "rebuildBudgetMs", "3")
            ccall("setSetting", "rebuildStepOutdoor", "10")
            toast("Balanced: the boosts on, your look settings untouched.")
            self:dirty()
        end, "Every boost on, but leaves your shadows, shapes and other look settings as they are." },
        { "Defaults", function()
            for _, id in ipairs({ "idleLightOnly", "adaptiveRebuild", "calmRebuild", "isoRoomOcclusion", "chunkCulling",
                    "fastDraw", "mergeCeilings", "dropWorldCopy", "fineMeshes" }) do xset(id, true) end
            ccall("setSetting", "rebuildBudgetMs", "4")
            ccall("setSetting", "rebuildStepOutdoor", "8")
            toast("Frame rate switches are back to Cairn's defaults.")
            self:dirty()
        end, "Puts the switches on this page back to how Cairn ships them." },
    } })

    add(NEW(xcheck("Skip the game's hidden 2D world (experimental)", "skip2d", false, "The game keeps drawing its own flat world under the 3D view, where you never see it. With this on, its floors and see-through tiles are not drawn while the 3D view is up (people, zombies, cars and items still are). Back in the game's own view (F7) everything is redrawn. The profiler card (Engine tab) shows the game's 2D world time, so you can compare on and off. Turn it off if anything goes missing.")))
    add(sec("f_cpu", "Processor (CPU)", true))
    add({ kind = "wrap", color = C.dim, text = function()
        local parts, t = {}, 0
        for f in (str(ccall("pcInfo")) .. "|"):gmatch("([^|]*)|") do table.insert(parts, f) end
        t = tonumber(parts[7]) or 0      -- pcInfo: ready|tier|name|score|gpu|vram|threads|...
        return "Older 4-core processors (like the i7-3770) are usually what limits the frame in Project Zomboid. These cut the processor's work." .. (t > 0 and (" This PC: " .. t .. " threads.") or "")
    end })
    add(NEW(xcheck("CPU saver", "cpuSaver", true, "Made for 4-core / 8-thread processors such as the i7-3770: the 3D world rebuilds in smaller slices and less often while you walk outdoors. On by itself on PCs with 8 threads or fewer.")))
    add(NEW(xcheck("Refresh light only when it changes", "idleLightOnly", true, "Standing still, the 3D world is rebuilt for the light only when the time of day has moved (6 game minutes) or every 20 seconds, instead of every 3 seconds.")))
    add(xcheck("Rebuild only when needed", "calmRebuild", true, "Standing still, the world rebuilds only when something changed. Outdoors it waits until you have walked a few tiles."))
    add(xcheck("Adaptive rebuild (fewer hitches)", "adaptiveRebuild", true, "Gives the world rebuild less time in frames that are already slow."))
    add(nslider("Rebuild time per frame (ms)", "rebuildBudgetMs", 1, 8, 1, 4, "How much of each frame the 3D world rebuild may use while you walk. Lower = higher frame rate, the far edge of the world fills in a little later."))
    add(nslider("Outdoor rebuild every (tiles)", "rebuildStepOutdoor", 3, 16, 1, 8, "Outdoors, the world is rebuilt after you walk this many tiles. Higher = less processor work; the world is built with a margin past the screen, so you won't see the edge."))

    add(sec("f_gpu", "Graphics card (GPU)", true))
    add(NEW(xcheck("Skip rooms hidden under roofs (iso)", "isoRoomOcclusion", true, "In the iso view, building insides hidden under their roofs and behind their walls are not drawn. The graphics card checks each room a frame late and never waits. Turn it off if a room shows up late.")))
    add(xcheck("Skip what's out of view", "chunkCulling", true, "The 3D world is drawn in 16 x 16-tile pieces, and pieces outside the screen are skipped."))
    add(xcheck("Fast world drawing (batched)", "fastDraw", true, "Draws the 3D world the way Sodium does in Minecraft: everything that shares a texture goes to the graphics card in one call. Far fewer draw calls, a big help when the processor is the bottleneck."))
    add(xcheck("Detailed 3D shapes", "fineMeshes", true, "Bevelled edges and rounder parts on furniture near you. Off = plain shapes, lighter on old graphics cards."))
    add(xcheck("Sun shadows in iso", "isoShadows", false, "The most costly look switch: a sun shadow map in the iso view. Off for the highest frame rate."))
    add({ kind = "text", color = C.good, text = function()
        local s = str(ccall("cullStatus"))
        return s ~= "" and ("Last frame: " .. s) or "In 3D, this shows how much of the world is drawn and skipped."
    end })

    add(sec("f_mem", "Memory right now", true))
    add({ kind = "mem" })
    add({ kind = "buttons", items = {
        { "Free memory now", function()
            local n = tonumber(ccall("freeMemory")) or 0
            memCache = nil
            toast(n > 0 and ("Freed " .. gb(n) .. " of the game's memory.") or "Nothing much to free right now: the game is already tidy.")
        end, "Asks Java to tidy up its memory now (the game may pause for a moment). It does this by itself anyway; this is for checking how much is really in use." },
    } })

    add(sec("f_limit", "The game's memory limit", true))
    add({ kind = "wrap", color = C.text, text = function()
        local m = memory()
        local ram, rec = tonumber(m.ram) or 0, tonumber(m.rec) or 0
        if ram <= 0 then return "The game may use up to " .. gb(m.max) .. " of RAM (Java's -Xmx)." end
        local t = "The game may use up to " .. gb(m.max) .. " of RAM (Java's -Xmx); this PC has " .. gb(ram) .. ". "
        if rec > (tonumber(m.max) or 0) + 256 then
            t = t .. "For this PC " .. gb(rec) .. " is better: room for big saves, mods and Cairn's 3D world, with plenty left for Windows and the graphics driver."
        else
            t = t .. "That's a good limit for this PC."
        end
        return t .. " More isn't better: past that, the game's memory clean-ups only take longer."
    end })
    add({ kind = "buttons", items = {
        { "Use the recommended limit", function()
            local m = memory()
            local rec = tonumber(m.rec) or 0
            if rec <= 0 then toast("Cairn couldn't read how much RAM this PC has.", C.warn) return end
            if (tonumber(m.fileXmx) or 0) == rec then toast("The limit is already " .. gb(rec) .. " (from the next start).") return end
            setLimit(self, rec)
        end, "Sets -Xmx in the game's ProjectZomboid64.json to the recommended value for this PC (a backup is made first). Takes effect when you next start the game." },
        { "Put the original back", function()
            local why = str(ccall("restoreMemoryLimit"))
            memCache = nil
            if why == "" then toast("The game's original memory setting is back (from the next start).") else toast("Nothing to put back: " .. why .. ".", C.warn) end
            self:dirty()
        end, "Restores ProjectZomboid64.json from the backup Cairn made." },
    } })
    add({ kind = "wrap", color = C.dim, text = function()
        local m = memory()
        local lines = {}
        local fx = tonumber(m.fileXmx) or 0
        if str(m.file) == "" then
            table.insert(lines, "The game's ProjectZomboid64.json wasn't found next to the game, so the limit can't be changed from here. By hand: open that file in the game's folder and change -Xmx2048m to -Xmx" .. (tonumber(m.rec) or 4096) .. "m.")
        elseif fx > 0 and math.abs(fx - (tonumber(m.max) or 0)) > 128 then
            table.insert(lines, "Next start: " .. gb(fx) .. ".")
        end
        if m.backup == "true" then table.insert(lines, "Cairn's backup of the original is kept next to it (Steam's Verify files also puts the original back).") end
        if str(m.gc) ~= "" and str(m.gc) ~= "G1" then
            table.insert(lines, "The game runs the " .. str(m.gc) .. " garbage collector. G1, the game's default, suits most PCs best; ZGC wants a big heap and many CPU cores.")
        end
        return table.concat(lines, " ")
    end })

    add(sec("f_lean", "Lighter on memory", true))
    add(xcheck("Keep the 3D world only in video memory", "dropWorldCopy", true, "Once the 3D world is on the graphics card, Cairn lets go of its copy in the game's memory (tens of MB on a big world). If the graphics card loses it (alt-tab on some drivers), the world is simply built again."))
    add(xcheck("Merge plain ceilings", "mergeCeilings", true, "The undersides of floors (the ceilings you see from below) are joined into large pieces where the light is even, instead of two triangles per tile. Same picture, less to draw."))
    add(xcheck("Compressed textures", "compressTextures", false, "Keeps Cairn's own textures (model packs, materials, texture packs) a quarter of the size in video memory. Loads a little slower and fine detail softens slightly. Applies to textures loaded after you switch it (reload the packs). The game's own art isn't touched."))
    add({ kind = "wrap", color = C.good, text = function() local s = str(ccall("compressionStatus")); return s ~= "" and s ~= "off" and ("Compressed textures: " .. s) or "" end })
    add(nslider("LOD map cells kept in memory", "lodCellCache", 16, 256, 16, 48, "While the distant LOD world builds, map cells it has read are kept in memory, 0.44 MB each. 48 = 21 MB (it used to be 192 = 86 MB). Fewer only means re-reading a cell from the disk cache now and then."))

    add(sec("f_fast", "Draw less", true))
    add(xcheck("Hold my frame rate", "autoQuality", false, "Lowers the graphics quality step by step while the 3D view runs below the target below, and raises it again after 30 seconds well above it. Your chosen quality stays saved."))
    add(cflagSlider("Frame rate to hold", "autoQualityFps", 30, 144, 1, 50, "Used by Hold my frame rate."))
    add(xcheck("Skip what's hidden behind buildings (experiment)", "xOcclusion", false, "Overview and photo mode: pieces of the world fully hidden behind buildings and hills are skipped, checked by the graphics card a frame late (it never waits). Helps most in towns; on open ground it does nothing. Turn it off if anything pops in."))
    add({ kind = "text", color = C.good, text = function()
        local s = str(ccall("cullStatus"))
        return s ~= "" and ("Last frame: " .. s) or "In 3D, this shows how many pieces of the world are drawn and skipped."
    end })
    add(ccheck("Smooth world rebuild", "smoothRebuild", true, "Rebuilds the 3D world a little each frame while you walk instead of all at once: no walking stutter."))
    add({ kind = "wrap", color = C.faint, text = function() return "The biggest costs are the 3D world radius (World tab), shadows and anti-aliasing (Graphics tab), and the distant LOD world's view distance (Photo mode tab)." end })
end)

-- ---------------------------------------------------------------- Photo mode tab

local function farSight() return AtomicsFarSight end
local function lodLua() return PZ3DDistantHorizons end

local photoRows = rowsOf(function(self, add)
    add(sec("p_start", "Photo mode", true))
    add({ kind = "buttons", items = {
        { "Start photo mode  (Ctrl+F7)", function() if CairnAPI and CairnAPI.togglePhoto then if ArfSettings and ArfSettings.toggle then pcall(ArfSettings.toggle) end; CairnAPI.togglePhoto() end end,
            "The game pauses, every bit of UI hides and a free camera flies anywhere. Ctrl+F7 or Escape to leave." },
        { "LOD world on/off  (F9, photo mode)", function()
            local a = CairnAPI
            if a and a.toggleLod then local ok, on = pcall(a.toggleLod); if ok then toast("Distant LOD world " .. (on and "on" or "off")) end end
        end, "The distant world past the full-detail 3D world." },
    } })
    add({ kind = "wrap", color = C.dim, text = function()
        return "Drag with the left mouse button to orbit, mouse wheel for closer / further, WASD to move (Shift = faster), Q / E down / up, Z / X lens. Ctrl+F7 or Escape back to the game."
    end })
    add(xcheck("Be there", "xPhotoWorld", true, "Wherever the camera flies it is as if you were there: every floor, interior and roof is built around it, zombies, players and cars there are shown (even ones your character can't see), rooms you haven't looked into get their real light, and the game's own 3D characters are drawn there."))

    add(sec("p_far", "How far you see", true))
    add({ kind = "wrap", color = C.text, text = function()
        return "Two distances. The loaded area (FarSight) is the part of the map the game keeps in memory with everything in it: zombies, interiors, furniture. Past it, the distant LOD world draws the land, roads, water, buildings and trees from the map files, and that can reach the whole map."
    end })
    add({ kind = "combo", label = "View distance (LOD world)",
        tip = "How far the distant LOD world reaches. Past 4096 tiles it switches to a very light far ring (512 x 512-tile blocks), so even Unlimited costs only some tens of MB of video memory. Applies at once.",
        items = function()
            local t = {}
            local D = lodLua()
            for _, c in ipairs((D and D.FAR_CHOICES) or {}) do table.insert(t, c.label) end
            if #t == 0 then t = { "(distant LOD world not loaded)" } end
            return t
        end,
        get = function()
            local D = lodLua()
            if not (D and D.far and D.FAR_CHOICES) then return 1 end
            local f = D.far()
            for i, c in ipairs(D.FAR_CHOICES) do if c.tiles == f then return i end end
            return 1
        end,
        set = function(i)
            local D = lodLua()
            if not (D and D.setFar and D.FAR_CHOICES and D.FAR_CHOICES[i]) then return end
            D.setFar(D.FAR_CHOICES[i].tiles)
            toast(i == #D.FAR_CHOICES and "Unlimited view: the LOD world now reaches the whole map. The far land fills in over the next minute." or ("View distance: " .. D.FAR_CHOICES[i].label))
            self:dirty()
        end })
    add({ kind = "text", color = C.good, text = function()
        local a = CairnAPI
        if a and a.lodStatus then local ok, st = pcall(a.lodStatus); if ok and st then return "LOD: " .. tostring(st) end end
        return "LOD: not loaded"
    end })

    add({ kind = "wrap", color = C.faint, text = function() return "The loaded area (FarSight), how much of the map the game keeps around you, is in the Experimental tab." end })

    add(sec("p_look", "Look", false))
    add(ccheck("Cinematic colour and exposure", "cinematicColor", true, "Eyes adjust gently between bright outdoors and dim rooms, filmic contrast, a light vignette."))
    add(ccheck("Flashlight and headlight beams", "lightCones", true, "Flashlights, headlights, tail and brake lights and police light bars light the 3D world at night."))
    add(ccombo("Found footage filter", "footage", (CairnOptions and CairnOptions.FOOTAGE_LABELS) or { "Off", "Light", "Heavy" }, 1,
        "Camcorder look over the whole screen: grain, scanlines, REC and date."))
end)

-- ---------------------------------------------------------------- Maps tab (custom maps)

-- The Cairn Maps mod (Zomboid/mods/CairnMaps) holds the custom maps folder; switched on for new
-- games, its maps show in the game's New Game map list.
local function inGame() return getPlayer and getPlayer() ~= nil end

local function modActive(id)
    local ok, on = pcall(function() return ActiveMods.getById("default"):isModActive(id) end)
    return ok and on == true
end

local function mapsModId() return CairnAPI and CairnAPI.mapsModId and CairnAPI.mapsModId() or "CairnMaps" end
local function mapsModActive() return modActive(mapsModId()) end

-- the game knows this mod (it reads the mods folder at start; Cairn makes it look again first)
local function modKnown(id)
    local ok, m = pcall(function() return getModInfoByID(id) end)
    return ok and m ~= nil
end

-- switches mods on or off for new games, from the main menu, then has the game reload its mods
local function setModsOn(ids, on, done)
    if inGame() then
        toast("Maps are switched on from the main menu: quit to the main menu first.", C.warn)
        return false
    end
    local ok, err = pcall(function()
        if CairnAPI and CairnAPI.refreshMods then CairnAPI.refreshMods() end
        local mods = ActiveMods.getById("default")
        for _, id in ipairs(ids) do mods:setModActive(id, on) end
        saveModsFile()
    end)
    if not ok then toast("Couldn't switch the mod: " .. tostring(err) .. ". Switch it on in Mods instead.", C.warn) return false end
    toast(done)
    -- the game reloads its Lua with the new mod list, like the Mods screen does
    pcall(function() getCore():ResetLua("default", "modsChanged") end)
    return true
end

local function setMapsMod(on)
    return setModsOn({ mapsModId() }, on, on and "Custom maps on: the game reloads its mods now. Then New Game and pick your map." or "Custom maps off.")
end

-- maps made with KnoxMap (real places from OpenStreetMap), each a mod of its own in Zomboid/mods
local KNOXMAP_URL = "https://github.com/spytheeuclidean-a11y/knoxmap/releases/latest"

local function readKnox()
    local out = {}
    for line in str(ccall("knoxMaps")):gmatch("[^\n]+") do
        local f = split(line, "|")
        table.insert(out, { id = f[1] or "", name = f[2] or "", title = f[3] or "", cells = tonumber(f[4]) or 0,
            spawns = f[5] == "1", require = f[6] or "", mb = f[7] or "0", big = f[8] == "1", status = f[9] or "", folder = f[10] or "" })
    end
    return out
end

local function openUrlOrCopy(url)
    local ok = pcall(function() openUrl(url) end)
    if ok then toast("Opened " .. url .. " in your browser.") else copy(url) end
end

local function readMaps()
    local out = {}
    local raw = str(ccall("maps"))
    for line in raw:gmatch("[^\n]+") do
        local f = split(line, "|")
        table.insert(out, { folder = f[1] or "", title = f[2] or "", status = f[3] or "", cells = tonumber(f[4]) or 0,
            desc = f[5] or "", lots = f[6] or "", mb = f[7] or "0" })
    end
    return out
end

local mapRows = rowsOf(function(self, add)
    add(sec("m_folder", "Custom maps", true))
    add({ kind = "wrap", color = C.text, text = function()
        return "Your own maps, ready for when we make them. Each map is a folder in Cairn's maps folder (the Cairn Maps mod in your Zomboid/mods folder). Switch custom maps on, then pick the map in New Game like any other map. In 3D the distant LOD world and everything else work on them too."
    end })
    add({ kind = "wrap", color = C.dim, text = function() return "Folder: " .. str(ccall("mapsFolder")) end })
    add({ kind = "buttons", items = {
        { "Open maps folder", function()
            local ok = ccall("openMaps")
            toast(ok and "Opened the maps folder." or ("The folder is " .. str(ccall("mapsFolder")) .. " (path copied)."))
            if not ok then copy(str(ccall("mapsFolder"))) end
        end, "Open Cairn's custom maps folder in your file manager (it is made the first time)." },
        { "Copy path", function() copy(str(ccall("mapsFolder"))); toast("Maps folder path copied.") end, "Copy the maps folder's path to the clipboard." },
        { "New map", function()
            local n = str(ccall("newMap", "My Map"))
            if n ~= "" then toast("Made the map folder \"" .. n .. "\" with a map.info and spawnpoints.lua to fill in. Rename it as you like.") else toast("Couldn't make a map folder.", C.warn) end
            self:dirty()
        end, "A new map folder from Cairn's template: map.info, spawnpoints.lua and a note. Export your map from WorldEd into it." },
        { "Rescan", function() self:dirty() end, "Read the maps folder again." },
    } })
    add({ kind = "check", label = "Use custom maps in new games",
        tip = "Switches the Cairn Maps mod on for new games (from the main menu; the game reloads its mods). Your maps then show in New Game's map list. Saves you already have keep their own mods.",
        get = mapsModActive, set = function(v) setMapsMod(v) end })
    add({ kind = "text", color = C.good, text = function()
        if inGame() then return "In game: quit to the main menu to start a game on a custom map." end
        return mapsModActive() and "On: press New Game and pick your map in the map list." or "Off: tick it above to play your maps."
    end })

    local maps = readMaps()
    local ready = 0
    for _, m in ipairs(maps) do if m.status == "ready" then ready = ready + 1 end end
    add(sec("m_list", "Your maps (" .. #maps .. ", " .. ready .. " ready)", true))
    if #maps == 0 then
        add({ kind = "wrap", color = C.dim, text = function()
            return "No maps yet. Press New map for a folder to start from, or copy a map's folder (the one with map.info in it, from WorldEd or another map mod's media/maps) into the maps folder."
        end })
    end
    for _, m in ipairs(maps) do
        local good = m.status == "ready"
        add({ kind = "text", color = good and C.good or C.warn, text = function() return m.title .. (m.title ~= m.folder and ("   (" .. m.folder .. ")") or "") end })
        add({ kind = "wrap", color = C.dim, text = function()
            local t = m.cells .. " map cell" .. (m.cells == 1 and "" or "s") .. ", " .. m.mb .. " MB  -  " .. (good and "ready to play" or m.status)
            if m.lots ~= "" then t = t .. "  -  sits next to: " .. m.lots end
            if m.desc ~= "" then t = t .. ".  " .. m.desc end
            return t
        end })
        add({ kind = "buttons", items = {
            { "Play this map", function()
                if not good then toast(m.title .. " isn't ready yet: it " .. m.status .. ".", C.warn) return end
                if inGame() then toast("Quit to the main menu first, then New Game and pick " .. m.title .. ".", C.warn) return end
                if mapsModActive() then
                    toast("Press New Game and pick " .. m.title .. " in the map list.")
                else
                    setMapsMod(true)
                end
            end, "Switch custom maps on (if they aren't), then pick this map in New Game." },
        } })
    end
    -- KnoxMap
    local knox = readKnox()
    local kready = 0
    for _, m in ipairs(knox) do if m.status == "ready" then kready = kready + 1 end end
    add(sec("m_knox", "KnoxMap maps (" .. #knox .. ", " .. kready .. " ready)", true))
    add({ kind = "wrap", color = C.text, text = function()
        return "KnoxMap by euclid80tr turns any real place into a Project Zomboid map: real streets, buildings you can walk into, water and parks from OpenStreetMap. Its Install button puts each map in your mods folder, and Cairn finds them here: switch one on and start a new game on it. Cairn's 3D, photo mode and distant LOD world work on them like any map."
    end })
    add({ kind = "buttons", items = {
        { "Rescan", function() self:dirty() end, "Look for maps KnoxMap has installed since (no restart needed)." },
        { "Open mods folder", function()
            local ok = ccall("openModsFolder")
            if not ok then copy(str(ccall("modsFolder"))) end
        end, "The game's mods folder, where KnoxMap installs its maps (one folder per map)." },
        { "Get KnoxMap", function() openUrlOrCopy(KNOXMAP_URL) end, "KnoxMap's download page (free, open source; runs on Windows, Linux and macOS). Make a map there: Generate, Build, Compile, Install." },
    } })
    if #knox == 0 then
        add({ kind = "wrap", color = C.dim, text = function()
            return "No KnoxMap maps yet. In KnoxMap: choose an area, Generate map, then Build, Compile and Install. Press Rescan here afterwards."
        end })
    end
    for _, m in ipairs(knox) do
        local good = m.status == "ready"
        add({ kind = "text", color = good and C.good or C.warn, text = function() return m.title end })
        add({ kind = "wrap", color = C.dim, text = function()
            local t = m.cells .. " map cell" .. (m.cells == 1 and "" or "s") .. ", " .. m.mb .. " MB  -  mod " .. m.id .. "  -  " .. (good and "ready to play" or m.status)
            if m.require ~= "" then
                t = t .. "  -  needs " .. m.require .. (modKnown(m.require) and "" or " (not installed: subscribe to it on the Workshop)")
            end
            return t
        end })
        if m.big then
            add({ kind = "wrap", color = C.season, text = function()
                local mem = memory()
                local want = tonumber(ccall("bigMapLimit")) or 0
                local have = tonumber(mem.fileXmx) or 0
                if have <= 0 then have = tonumber(mem.max) or 0 end
                if want > 0 and have + 256 < want then
                    return "A big map: it wants more memory than the game has (" .. gb(have) .. "). Raise the limit to " .. gb(want) .. " before you play it."
                end
                return "A big map: the game's memory limit (" .. gb(have) .. ") is enough for it."
            end })
        end
        local items = {
            { "Play this map", function()
                if not good then toast(m.title .. " isn't ready: it " .. m.status .. ".", C.warn) return end
                if inGame() then toast("Quit to the main menu first, then New Game and pick " .. m.title .. ".", C.warn) return end
                if m.require ~= "" and not modKnown(m.require) then
                    toast(m.title .. " needs the " .. m.require .. " mod: subscribe to it on the Workshop first.", C.warn) return
                end
                if modActive(m.id) then toast("Press New Game and pick " .. m.title .. " in the map list. Start a new world: saves you have keep their own map.") return end
                local ids = { m.id }
                if m.require ~= "" then table.insert(ids, 1, m.require) end
                setModsOn(ids, true, m.title .. " is on: the game reloads its mods now. Then New Game and pick it in the map list.")
            end, "Switches this map's mod on (and any mod it needs), then pick it in New Game. Always start a new world for a map." },
        }
        if m.big then
            table.insert(items, { "Raise the memory limit", function()
                local want = tonumber(ccall("bigMapLimit")) or 0
                if want <= 0 then toast("Cairn couldn't read how much RAM this PC has.", C.warn) return end
                setLimit(self, want)
            end, "Sets the game's memory limit (-Xmx) for big maps: a third of this PC's RAM. A backup is kept; the Performance & memory tab puts it back. Takes effect the next time the game starts." })
        end
        add({ kind = "check", label = "On for new games", tip = "Switches this KnoxMap map's mod on or off (from the main menu; the game reloads its mods).",
            get = function() return modActive(m.id) end,
            set = function(v) setModsOn({ m.id }, v, m.title .. (v and " on: the game reloads its mods now." or " off.")) end })
        add({ kind = "buttons", items = items })
    end

    add(sec("m_help", "Making a map", false))
    add({ kind = "wrap", color = C.dim, text = function()
        return "Maps are made with the game's map tools (TileZed and WorldEd). Export into the map's folder here: the .lotheader and .lotpack files (and chunkdata in B42), then set where characters start in spawnpoints.lua. map.info's lots= line lists maps it sits next to (for example Muldraugh, KY); leave it empty for a map on its own, like an island."
    end })
end)

-- ---------------------------------------------------------------- Packs tab

local function readPacks()
    local list = {}
    for _, line in ipairs(split(str(ccall("packDetails")), "\n")) do
        local f = split(line, "|")
        if f[1] and f[1] ~= "" then
            table.insert(list, { id = f[1], name = f[2] ~= "" and f[2] or packName(f[1]), author = f[3] or "", desc = f[4] or "",
                where = f[5] or "", tiles = tonumber(f[6]) or 0, mats = tonumber(f[7]) or 0 })
        end
    end
    return list
end

-- model packs: Zomboid/cairn/modelpacks, "folder|name|author|desc|models|sprites|on|problem"
local function readModelPacks()
    local list = {}
    for _, line in ipairs(split(str(ccall("modelPacks")), "\n")) do
        local f = split(line, "|")
        if f[1] and f[1] ~= "" then
            table.insert(list, { id = f[1], name = f[2] ~= "" and f[2] or packName(f[1]), author = f[3] or "", desc = f[4] or "",
                where = "models", tiles = 0, mats = 0, models = tonumber(f[5]) or 0, sprites = tonumber(f[6]) or 0,
                on = f[7] == "on", problem = f[8] or "" })
        end
    end
    return list
end

local function packRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    if not self.packList then self.packList = readPacks() end

    add(sec("p_season", "Seasons", true))
    add(ccheck("Seasons follow the in-game calendar", "seasonalPacks", true,
        "Autumn Knox comes on by itself from September to November and Winter Knox from December to February (in-game date). Distant trees change too. Packs you tick yourself win over the season's pack."))
    add({ kind = "wrap", color = C.dim, text = function()
        local month, season, pack = seasonInfo()
        if month == "" then return "The season shows once you're in a game." end
        local s = "In game it is " .. month .. " (" .. season:lower() .. ")"
        if cget("seasonalPacks", true) ~= true then return s .. ". Seasons are off." end
        if pack ~= "" then return s .. ": " .. packName(pack) .. " is on for the season." end
        return s .. ": no season pack (spring and summer use Cairn's own look)."
    end })

    add(sec("p_packs", "Texture packs", true))
    add({ kind = "wrap", color = C.dim, text = function()
        local on = str(ccall("activePacks"))
        return (on ~= "" and ("In use now: " .. on .. ". ") or "No pack in use. ") .. "Click a pack to turn it on or off. When two packs change the same thing, the one higher up wins."
    end })
    if #self.packList == 0 then
        add({ kind = "wrap", color = C.warn, text = function() return "No texture packs found. Press Rescan after adding one." end })
    end
    for _, p in ipairs(self.packList) do
        add({ kind = "pack", pack = p, tip = p.desc,
            get = function() return CairnOptions and CairnOptions.packOn and CairnOptions.packOn(p.id) or false end,
            set = function(v)
                if CairnOptions and CairnOptions.setPack then CairnOptions.setPack(p.id, v) end
                toast(p.name .. (v and " on" or " off") .. " - the 3D world rebuilds with it now.")
            end })
    end
    add({ kind = "buttons", items = {
        { "Rescan folders", function()
            ccall("rescanPacks")
            self.packList = nil
            self:dirty()
            toast("Texture pack folders scanned again.")
        end, "Find new pack folders and reload changed files (pack.txt, tiles, materials) without restarting." },
        { "All off", function()
            for _, p in ipairs(self.packList or {}) do if CairnOptions and CairnOptions.packOn(p.id) then CairnOptions.setPack(p.id, false) end end
            toast("All texture packs you ticked are off (the season's pack follows the Seasons switch).")
        end, "Turn off every pack you ticked." },
    } })

    add(sec("p_models", "Model packs", true))
    if not self.modelList then self.modelList = readModelPacks() end
    add({ kind = "wrap", color = C.dim, text = function()
        return "Model packs swap the 3D models: drop a folder of .obj / .glb models into the model packs folder, tick it, and those objects change in the 3D world straight away. They replace Cairn's own model for the same sprite."
    end })
    if #self.modelList == 0 then
        add({ kind = "wrap", color = C.warn, text = function() return "No model packs yet. Put one in the folder below and press Rescan." end })
    end
    for _, p in ipairs(self.modelList) do
        add({ kind = "pack", pack = p, tip = p.problem ~= "" and ("Problem: " .. p.problem) or p.desc,
            get = function() return p.on == true end,
            set = function(v)
                if v and p.problem ~= "" then toast(p.name .. " can't load: " .. p.problem, C.warn) return end
                p.on = v
                ccall("setModelPack", p.id, v)
                toast(p.name .. (v and " on" or " off") .. " - models reload and the 3D world rebuilds.")
            end })
    end
    add({ kind = "buttons", items = {
        { "Rescan models", function()
            self.modelList = nil
            self:dirty()
            toast("Model pack folder scanned again.")
        end, "Find new model pack folders and check their files." },
        { "Reload models", function()
            ccall("reloadModelPacks")
            toast("Models reloaded from disk.")
        end, "Load the ticked packs' model files again (after you change a model in Blender or Blockbench)." },
    } })
    add({ kind = "wrap", color = C.faint, text = function() return "Model packs go in: " .. str(ccall("modelPackFolder")) end })

    add(sec("p_make", "Make your own", false))
    add({ kind = "wrap", color = C.text, text = function() return "Your packs go in: " .. str(ccall("packFolder")) end })
    add({ kind = "wrap", color = C.dim, text = function()
        return "One folder per pack, all parts optional: pack.txt (name, author, description, tint and floor rules), tiles/SPRITE.png (a game sprite's whole frame, any size, same proportions), floors/, materials/, rugs/, sky/, models/sprite_models.txt. The guide is docs/TEXTURE_PACKS.md in the mod folder. Folders starting with _ are ignored."
    end })
    add({ kind = "buttons", items = {
        { "Export sprites around me", function() local n = Cairn_exportNearby and Cairn_exportNearby(8) or 0; toast("Exporting " .. tostring(n or 0) .. " sprites (8 tiles around you)...") end,
            "Saves every sprite within 8 tiles as a PNG in the exact layout a pack's tiles/ folder uses." },
        { "Bigger area (16 tiles)", function() local n = Cairn_exportNearby and Cairn_exportNearby(16) or 0; toast("Exporting " .. tostring(n or 0) .. " sprites (16 tiles around you)...") end, "" },
    } })
    add({ kind = "wrap", color = C.faint, text = function() return "Exported pictures go to: " .. str(ccall("exportFolder")) end })
    return rows
end

-- ---------------------------------------------------------------- Sprites tab

ArfSettings.spriteView = ArfSettings.spriteView or { near = true, kind = "", sort = 0, filter = "" }
ArfSettings.recent = ArfSettings.recent or {}

local CHOICES = nil
local function choices()
    if not CHOICES then
        CHOICES = split(str(ccall("modelChoices")), ",")
        if #CHOICES == 0 then CHOICES = { "BILLBOARD", "DECAL" } end
    end
    return CHOICES
end
local function choiceLabel(c)
    if c == "BILLBOARD" then return "Standing picture (billboard)" end
    if c == "DECAL" then return "Flat on the floor (decal)" end
    return pretty(c)
end

local function assign(name, what)
    local ok = ccall("assignModel", name, what) == true
    if ok and what ~= "" then
        table.insert(ArfSettings.recent, 1, { name = name, what = what })
        while #ArfSettings.recent > 12 do table.remove(ArfSettings.recent) end
        toast(name .. " is now " .. choiceLabel(what) .. ". Saved in Zomboid/cairn/models/sprite_models.txt.")
    elseif ok then
        for i, r in ipairs(ArfSettings.recent) do if r.name == name then table.remove(ArfSettings.recent, i) break end end
        toast(name .. ": your model removed, back to Cairn's own.")
    else
        toast("Could not save that model for " .. tostring(name) .. ".", C.warn)
    end
    return ok
end

local MAXLIST = 300

local function spriteRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    local v = ArfSettings.spriteView
    add(sec("s_info", "Sprites without a 3D model", true))
    add({ kind = "wrap", color = C.dim, text = function()
        return "Cairn draws these as boxes painted with their picture, or flat on a wall, because it has no 3D model for them yet. Give one a model and it changes in 3D straight away. Click a name to copy it."
    end })
    add({ kind = "check", label = "Hide them in 3D  (F6)", tip = "Hide every sprite in this list from the 3D view (the bindable F6 key does the same).",
        get = function() return ccall("flagOr", "hideUnassigned", false) == true end,
        set = function(on) ccall("setFlag", "hideUnassigned", on) toast(on and "Sprites without a 3D model hidden." or "Sprites without a 3D model shown.") end })
    add({ kind = "chips", items = {
        { "Around me now", function() return v.near end, function() v.near = true end },
        { "Everything seen", function() return not v.near end, function() v.near = false end },
    } })
    add({ kind = "chips", items = {
        { "All", function() return v.kind == "" end, function() v.kind = "" end },
        { "Boxes", function() return v.kind == "box" end, function() v.kind = "box" end },
        { "On walls", function() return v.kind == "wall" end, function() v.kind = "wall" end },
        { "Most common", function() return v.sort == 0 end, function() v.sort = 0 end },
        { "A-Z", function() return v.sort == 1 end, function() v.sort = 1 end },
    } })

    if #ArfSettings.recent > 0 then
        add(sec("s_recent", "Given a model this session", true))
        for _, r in ipairs(ArfSettings.recent) do
            add({ kind = "sprite", name = r.name, assigned = r.what, tip = "Undo puts it back to Cairn's own handling." })
        end
    end

    add(sec("s_list", "The list", true))
    local lines = split(str(ccall("unassigned", MAXLIST, v.near, v.filter or "", v.kind, v.sort)), "\n")
    local total = tonumber(ccall("unassignedCount", v.near)) or 0
    self.spriteNames = {}
    local shown = 0
    for _, line in ipairs(lines) do
        local f = split(line, "|")
        if f[1] and f[1] ~= "" then
            shown = shown + 1
            table.insert(self.spriteNames, f[1])
            add({ kind = "sprite", name = f[1], drawn = f[2], now = tonumber(f[3]) or 0, most = tonumber(f[4]) or 0,
                group = f[5] or "", custom = f[6] or "", tip = "Click the name to copy it. Give model picks a 3D model for this sprite; PNG saves its picture for a texture pack." })
        end
    end
    local filt = v.filter or ""
    add({ kind = "text", color = C.dim, text = function()
        if shown == 0 then
            if total == 0 then return v.near and "Nothing here: everything around you has a 3D model. (Enter a 3D view to scan.)" or "Nothing seen yet. Enter a 3D view (F7) to scan." end
            return "No match for \"" .. filt .. "\"."
        end
        return "Showing " .. shown .. (shown < total and (" of " .. total) or "") .. (filt ~= "" and (" matching \"" .. filt .. "\"") or "")
            .. (shown >= MAXLIST and " (search to narrow it down)" or "")
    end })
    add({ kind = "buttons", items = {
        { "Export these as PNG", function()
            local n = ccall("exportNames", table.concat(self.spriteNames or {}, ",")) or 0
            toast("Exporting " .. tostring(n) .. " sprite pictures to " .. str(ccall("exportFolder")))
        end, "Saves the pictures of every sprite shown above for a texture pack (tiles/ layout)." },
        { "Copy all names", function() copy(table.concat(self.spriteNames or {}, "\n")) end, "Copies every name shown above, one per line." },
        { "Refresh", function() self:dirty() end, "" },
    } })
    add({ kind = "wrap", color = C.faint, text = function()
        return "The full list (most common first) is also written to " .. str(ccall("unassignedFile")) .. ". Models you give are kept in Zomboid/cairn/models/sprite_models.txt (same format as Cairn's own list)."
    end })
    return rows
end

-- ---------------------------------------------------------------- Experimental tab

local function experimentRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    add({ kind = "wrap", color = C.text, text = function()
        return "Experiments: screen effects, vision modes and more. Everything here starts off and may cost a little frame rate: turn one on, look around, and turn it off again if it isn't worth it on your PC. Effects stack, so try mixing them."
    end })
    add(sec("x_views", "Experimental views", true))
    add(xcheck("First person view", "xViewFirst", false, "Adds first person to F7: Off, 3D iso, First person. Eye level, with mouse look. Off: F7 only goes 3D iso and off."))
    add(xcheck("First person: sandbox controls", "xFpControls", true, "Left click attacks, right-click tap uses, hold right click aims, Left Ctrl sprints, Left Shift sneaks, Space interacts and climbs, G shoves. Off: the game's own keys."))
    add(NEW(xcheck("Hills (visual only)", "xHills", false, "Rolling hills, ridges and the odd big peak in the 3D view; towns, roads and water stay level. Visual only: the game underneath stays flat, so shots, line of sight and cars follow flat ground. Ported from the Cairn360 engine's Hills mod.")))
    add(NEW(cflagSlider("Hill height (metres)", "hillsTall", 3, 90, 1, 32, "How tall an ordinary high ridge is; big peaks go higher.")))
    do  -- Vulkan through Zink: a restart into a Vulkan session (CairnVulkan.lua)
        local st = CairnAPI and CairnAPI.vulkanStatus and CairnAPI.vulkanStatus() or "missing"
        local label = st == "running" and "Restart on OpenGL (now running on Vulkan)"
            or (st == "ready" and "Restart on Vulkan (Zink)" or "Vulkan (Zink): needs opengl32.dll")
        add(NEW({ kind = "buttons", items = {
            { label, function() if CairnVulkan then CairnVulkan.ask() end end,
              "Experimental. Restarts Project Zomboid with Mesa's Zink, which runs the game's OpenGL on Vulkan. Put a Windows Zink build's opengl32.dll in Zomboid/cairn/vulkan first. Often slower than NVIDIA's own OpenGL. The next normal start is OpenGL again." },
        } }))
    end
    add(NEW(xcheck("Cairn loot screen (E)", "xCairnLoot", true, "E opens Cairn's two-panel loot screen in any 3D view: you on the left, nearby containers as tabs on the right, Take all. Shift+E opens the game's own windows.")))
    add(xcheck("First person: interact and loot menu", "xFpLoot", true, "What you look at within reach is outlined. Right click opens its menu: wheel chooses, right click takes or uses, Shift + right click takes all of it, X swaps items and actions. Looking away closes it. E opens the inventory."))
    add(xcheck("No game item highlights", "noGameHighlight", true, "Stops the game's own highlight on items and containers in every view, the normal view too. Placing something keeps its red and green. Cairn's first-person outline stays."))
    add({ kind = "wrap", color = C.dim, text = function() return "3D iso is Cairn360's main view. First person is an experiment: switch it on above to add it to F7." end })
    -- 20 screen effects (all off to start); they stack, applied top to bottom
    add(sec("x_fx_lens", "Lens and camera", true))
    add(xcheck("Vignette", "xFxVignette", false, "Darkens the corners of the screen, like a real camera lens."))
    add(xcheck("Film grain", "xFxGrain", false, "Fine moving noise over the picture, like film stock."))
    add(xcheck("Chromatic aberration", "xFxChroma", false, "Red and blue split apart towards the screen edges, like a cheap lens."))
    add(xcheck("Fisheye lens", "xFxFisheye", false, "Bends the picture outwards like a wide-angle security camera."))
    add(xcheck("Tilt-shift (miniature town)", "xFxTiltShift", false, "Blurs the top and bottom of the screen so the iso view looks like a tiny model town."))
    add(xcheck("Cinematic letterbox", "xFxLetterbox", false, "Black bars at the top and bottom for a movie look."))
    add(xcheck("Heat haze", "xFxHeatHaze", false, "A gentle shimmer over everything, like a hot summer day in Kentucky."))
    add(sec("x_fx_colour", "Colour and style", true))
    add(xcheck("Vibrant colours", "xFxVibrance", false, "Boosts colour saturation for a punchier picture."))
    add(xcheck("Sharpen", "xFxSharpen", false, "Crisper edges and detail."))
    add(xcheck("Soft glow", "xFxGlow", false, "Bright areas bleed a soft dreamy glow."))
    add(xcheck("Noir (black and white)", "xFxNoir", false, "The world in black and white."))
    add(xcheck("Sepia (old photo)", "xFxSepia", false, "Warm brown tones, like an old photograph."))
    add(xcheck("Cartoon colours (posterize)", "xFxPosterize", false, "Flattens colours into bands like a cel-shaded cartoon."))
    add(xcheck("Ink outlines", "xFxInk", false, "Dark comic-book lines along edges. Pairs well with cartoon colours."))
    add(xcheck("Retro pixels", "xFxPixelate", false, "Big chunky pixels for a retro look."))
    add(xcheck("CRT scanlines", "xFxScanlines", false, "Old TV scanlines across the screen."))
    add(sec("x_fx_vision", "Vision modes", true))
    add(xcheck("Night vision", "xFxNightVision", false, "Green night-vision goggles: see in the dark."))
    add(xcheck("Thermal vision", "xFxThermal", false, "Heat-camera colours: dark is cold blue, bright is hot yellow."))
    add(sec("x_fx_survival", "Survival feedback", true))
    add(xcheck("Low health pulse", "xFxLowHealth", false, "Below half health the screen edges pulse red, faster as it drops."))
    add(xcheck("Zombie danger sense", "xFxDanger", false, "The screen edges darken red when zombies get within 8 tiles of you on your floor."))
    add(sec("x_obj", "Objects and streets", true))
    add(xcheck("Wires between power poles", "xPoleWires", false, "Wires hang from every insulator on the power poles' crossarms to the next pole along the line, sagging under their weight (best with the Atomic Town Props model pack). Very little memory."))
    add(sec("x_farsight", "Loaded area (FarSight)", true))
    add({ kind = "combo", label = "Loaded area",
        tip = "How much of the map the game keeps loaded around your character, with everything in it. Photo mode, and a 3D world radius past about 70, need a bigger area.  Bigger areas need much more memory (RAM) and CPU; a new size applies when you load a save.",
        items = function()
            local F = farSight()
            local t = {}
            for _, p in ipairs((F and F.PRESETS) or {}) do table.insert(t, p.label) end
            if #t == 0 then t = { "(FarSight not loaded)" } end
            return t
        end,
        get = function() local F = farSight(); return (F and F.presetIndex and F.presetIndex()) or 1 end,
        set = function(i)
            local F = farSight()
            if F and F.setPreset and F.setPreset(i) then
                toast(F.inGame and "Loaded area saved: quit to the main menu and load your save to apply it." or "Loaded area set: it applies when you load a save.", C.warn)
            end
            self:dirty()
        end })
    add({ kind = "wrap", color = C.dim, text = function()
        local F = farSight()
        if not (F and F.tilesFor and F.presetIndex) then return "" end
        local tiles = F.tilesFor(F.presetIndex())
        local times = (tiles * tiles) / (152 * 152)
        local note
        if times <= 1.05 then note = "about the game's normal memory use"
        elseif times < 2.2 then note = string.format("about %.1fx the chunks of the normal game: a few GB more RAM", times)
        else note = string.format("about %.1fx the chunks of the normal game: needs a lot of RAM (16 GB+), and raise Java's -Xmx", times) end
        return tiles .. " x " .. tiles .. " tiles loaded around you, " .. note .. "."
    end })
    add({ kind = "text", color = C.good, text = function()
        local st = AtomicsFarSight_status and AtomicsFarSight_status() or "FarSight not loaded"
        return "Now: " .. tostring(st)
    end })
    add({ kind = "wrap", color = C.faint, text = function()
        return "Why not unlimited here? The loaded area holds every square of the map in memory with its objects, zombies and lighting; the whole map would need many times the RAM of any PC. The distant LOD world's View distance (Photo mode tab) is the unlimited one. If a big area crashes while loading, create an empty file AtomicsFarSight.disable in your Zomboid folder to go back to normal."
    end })

    return rows
end

-- the Camera tab holds the keys and controllers too
local function cameraKeyRows(self)
    local rows = cameraRows(self)
    for _, r in ipairs(controlRows(self)) do table.insert(rows, r) end
    return rows
end

-- ---------------------------------------------------------------- Engine tab

local function engineRows(self)
    local rows = {}
    local function add(r) table.insert(rows, r) end
    local function note(t) add({ kind = "wrap", color = C.dim, text = function() return t end }) end
    add(sec("e_light", "Light and air", true))
    add(lookSlider("Sunlight in the air", "volumetric", 0, 1.5, 0.05, 0.5, "Sunbeams and shadows you can see in the air. Needs shadows and ambient occlusion on."))
    add(lookSlider("Ground mist", "mist", 0, 1, 0.05, 0.25, "Soft mist low to the ground, thicker in fog and rain."))
    add(lookSlider("Bounced light", "bounce", 0, 1.5, 0.05, 0.6, "Daylight bounces warm off the ground and cool from the sky into shaded walls and undersides."))
    add(lookSlider("Lamp glow in the air", "lampHaze", 0, 1.5, 0.05, 0.6, "Lamps at night glow softly in the air around them. Needs ambient occlusion on."))
    add(lookSlider("Ambient occlusion strength", "aoStrength", 0, 2, 0.05, 1, "Soft shade in corners and under furniture, measured from how much open sky each point can see."))
    add(lookSlider("Cloud shadows", "cloudShadow", 0, 1, 0.05, 0.5, "Shadows of passing clouds drift over the ground with the wind, more under a fuller sky."))
    add(xcheck("Moving clouds in the sky", "skyClouds", true, "A cloud layer that follows the weather and wind, over the painted sky. Overview, First person and photo mode."))
    add(xcheck("Deferred lamps", "deferredLamps", true, "Every lit lamp is drawn on its own, with no limit of 32. Needs Full lighting. Off: the older lamps."))
    add(xcheck("Lamp shadows", "lampShadows", false, "Experiment: lamps cast shadows, found through the depth of the picture. Shows false shadows and stripes for now."))
    add(sec("e_surface", "Surfaces", true))
    add(xcheck("Ocean-style water waves", "fftWater", true, "Water moves with a real wave simulation that follows the wind. Off: the simpler ripples."))
    add(lookSlider("Wet ground reflections", "wet", 0, 1, 0.05, 0.7, "In rain, puddles on open ground mirror the world in the 3D iso view."))
    add(sec("e_lens", "First person lens", true))
    add(lookSlider("Wide view correction", "panini", 0, 1, 0.05, 0.5, "Panini projection: keeps shapes at the edges of a wide view from stretching."))
    add(sec("e_game", "Smoother game", true))
    add(xcheck("Fill containers over several frames", "lootSpread", true, "Single player: less stutter while walking into new areas. A container you open sooner fills as usual."))
    add(xcheck("Far zombies update less often", "zombieThin", true, "Single player, in the 3D views: more frame rate in crowds. Zombies near you or hunting stay in full detail. Far ones may move a little less smoothly."))
    add(xcheck("First person: no view cone", "xFpVision", true, "First person shows only what's ahead, so the game's view cone doesn't also hide things. This changes what your character can see."))
    add(sec("e_scale", "Upscaling", true))
    add(nslider("Render scale (%)", "renderScalePct", 50, 100, 5, 100, "Draws the 3D world at fewer pixels and sharpens it back up to your screen. 100 = off. The biggest frame rate gain on weaker graphics cards. Shader packs and photo mode stay at full size."))
    add({ kind = "buttons", items = {
        { "Quality 75%", function() ccall("setSetting", "renderScalePct", "75") end, "A small frame rate gain, hard to notice." },
        { "Balanced 65%", function() ccall("setSetting", "renderScalePct", "65") end, "A good gain, a little softer." },
        { "Performance 50%", function() ccall("setSetting", "renderScalePct", "50") end, "The biggest gain, visibly softer." },
        { "Off", function() ccall("setSetting", "renderScalePct", "100") end, "Full size." },
    } })
    add(xcheck("Multi-frame upscaling", "temporalUpscale", false, "Experiment: builds detail over several frames while upscaling, in the iso view too. Softer, and colours can shift, for now."))
    add(xcheck("Auto tune", "autoTune", true, "On by default. Holds your frame rate by itself: lowers resolution first, down to 60%, then graphics quality, and brings them back when there's room. Uses Frame rate to hold (Performance & memory)."))
    add(xcheck("Dynamic resolution", "dynamicRes", false, "Lowers the render scale in steps, down to 60%, while the frame rate is under the target set by Frame rate to hold."))
    add(sec("e_dlss", "NVIDIA DLSS (experiment)", true))
    add({ kind = "wrap", color = C.warn, text = function() return "For NVIDIA RTX cards, after downloading the files below. Takes over from Render scale. Moving zombies and cars may smear for now, and shader packs and photo mode stay without it. If it fails it switches itself off until you restart." end })
    add({ kind = "combo", label = "DLSS mode", tip = "How much DLSS upscales. Quality draws the most pixels, Ultra Performance the fewest.",
        items = function() return { "Off", "Quality", "Balanced", "Performance", "Ultra Performance" } end,
        get = function() return tonumber(str(ccall("setting", "dlssMode"))) or 1 end,
        set = function(i) ccall("setSetting", "dlssMode", tostring(i)) end })
    add({ kind = "buttons", items = {
        { "Download DLSS files", function() ccall("dlssDownload") end, "Fetches NVIDIA's files from NVIDIA's own GitHub release, and checks each one. Using them means accepting NVIDIA's DLSS licence, saved next to them." },
    } })
    add({ kind = "text", color = C.good, text = function()
        local st = str(ccall("dlssState"))
        if st == "ready" then return "DLSS files: downloaded and checked" end
        if st == "downloading" then return "DLSS files: downloading, " .. tostring(ccall("dlssPercent")) .. "%" end
        if st == "failed" then return "DLSS files: failed. " .. str(ccall("dlssProblem")) end
        return "DLSS files: not downloaded (" .. tostring(ccall("dlssSizeMb")) .. " MB)"
    end })
    add(sec("e_world", "World building", true))
    add(xcheck("Fuller windows and doors", "buildingDetail", true, "Drip caps, sill aprons, door plinths and thresholds on buildings. Needs 3D window and door frames, which the game's look turns off."))
    add(xcheck("Rebuild the 3D world only when needed", "calmRebuild", true, "Much less work for the processor: standing still, the world rebuilds when the game says something changed, and every second and a half for the light. Outdoors it rebuilds every 3 tiles walked. If a door or window is slow to update, switch this off and tell the author."))
    add(sec("e_tools", "Tools", true))
    add(xcheck("Graphics profiler", "profiler", false, "A card in the corner with frame time, graphics card time, render scale and memory."))
    add({ kind = "buttons", items = {
        { "Show the welcome again", function() if CairnOnboarding then ArfSettings.toggle(); CairnOnboarding.show() end end, "The setup screen: your PC, the look, the world and the controls." },
    } })
    add(sec("e_far", "Distant world", true))
    add(xcheck("Distant world in live views", "farLive", true, "Shows the map's distant land, roads and buildings past the full-detail world in Overview and First person, not only in photo mode. The iso view looks straight down at what's near, so it has none. Off: a little faster."))
    add({ kind = "buttons", items = {
        { "Distant world on / off  (F9)", function()
            local a = CairnAPI
            if a and a.toggleLod then local ok, on = pcall(a.toggleLod); if ok then toast("Distant world " .. (on and "on" or "off")) end end
        end, "Switches the distant world off everywhere, photo mode included." },
        { "How far it reaches", function() goTab(self, "Photo mode") end, "View distance is on the Photo mode tab." },
    } })
    add(sec("e_plan", "Engine roadmap", true))
    note("In this version: horizon ambient occlusion, sunlight in the air, ground mist, wet reflections, Panini lens, the distant world in live views, bounced light, lamp glow, cloud shadows, moving clouds, wave simulation, upscaling.")
    note("Still to build: bounced light from lamps, room-and-portal culling.")
    return rows
end

-- name, rows, what it holds (shown under the name), and the group it's listed under
local TABS = {
    { icon = "home", "Home", homeRows, sub = "views, quick settings, news", group = "Basics" },
    { icon = "graphics", "Graphics", gfxRows, sub = "quality, weather, sky", group = "Basics" },
    { icon = "look", "Look", lookRows, sub = "pick a look for the 3D view", group = "Basics" },
    { icon = "performance", "Performance & memory", perfRows, sub = "your PC, RAM, faster drawing", group = "Basics" },
    { icon = "world", "World", worldRows, sub = "roofs, iso view", group = "Basics" },
    { icon = "camera", "Camera & keys", cameraKeyRows, sub = "rotation, keys, controllers", group = "Basics" },
    { icon = "debug", "Debug", debugRows, sub = "status, errors", group = "More" },
}
ArfSettings.TABS_FOR_TEST = TABS   -- the Lua test harness walks every tab

-- ---------------------------------------------------------------- window

local MINW, MINH = 760, 520

-- the window's last place and size ("x,y,w,h" in Cairn's settings), kept on the screen
local function savedGeometry(sw, sh)
    local x, y, w, h = str(ccall("setting", "ui.window")):match("^(%-?%d+),(%-?%d+),(%d+),(%d+)$")
    w = clamp(tonumber(w) or W, math.min(MINW, sw - 20), math.max(MINW, sw - 20))
    h = clamp(tonumber(h) or H, math.min(MINH, sh - 20), math.max(MINH, sh - 20))
    x = tonumber(x) or math.floor((sw - w) / 2)
    y = tonumber(y) or math.floor((sh - h) / 2)
    return clamp(x, 0, math.max(0, sw - w)), clamp(y, 0, math.max(0, sh - h)), w, h
end

function ArfSettings:saveGeometry()
    ccall("setSetting", "ui.window", math.floor(self:getX()) .. "," .. math.floor(self:getY()) .. "," .. math.floor(self.width) .. "," .. math.floor(self.height))
end

function ArfSettings:new()
    applyTheme(savedTheme())
    menuOpacity = clamp(tonumber(str(ccall("setting", "ui.opacity"))) or 1, 0.6, 1)
    local fi = tonumber(str(ccall("setting", "ui.font"))) or 1
    if FONT_SIZES[fi] and FONT_SIZES[fi][2] then FONT = FONT_SIZES[fi][2] end
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local x, y, w, h = savedGeometry(sw, sh)
    local o = ISUIElement:new(x, y, w, h)
    setmetatable(o, self)
    self.__index = self
    o.tab = ArfSettings.lastTab or 1
    if o.tab > #TABS then o.tab = 1 end
    o.open = ArfSettings.openState or {}
    o.scroll = 0
    o.scrollTarget = 0
    o.rows = {}
    o.layout = {}
    o.focus = 1
    o.openAt = now()
    o.perf = {}
    o.perfAt = 0
    o.moveWithMouse = false
    return o
end

function ArfSettings:initialise()
    ISUIElement.initialise(self)
    self:makeSearch()
    self:rebuild()
end

function ArfSettings:makeSearch()
    if not ISTextEntryBox then return end
    if not self.search then
        local ok = pcall(function()
            local e = ISTextEntryBox:new(ArfSettings.spriteView.filter or "", SIDEW + PAD + 60, TITLEH + 9, 220, 20)
            e.font = FONT
            e:initialise()
            e:instantiate()
            pcall(function() e:setClearButton(true) end)
            self:addChild(e)
            self.search = e
        end)
        if not ok then self.search = nil end
    end
    if not self.find then
        -- the sidebar's search: finds settings in every tab
        local ok = pcall(function()
            local e = ISTextEntryBox:new(ArfSettings.findText or "", PAD, TITLEH + 12, SIDEW - PAD * 2, 22)
            e.font = FONT
            e:initialise()
            e:instantiate()
            pcall(function() e:setClearButton(true) end)
            self:addChild(e)
            self.find = e
        end)
        if not ok then self.find = nil end
    end
end

-- every setting whose name or help text has the words typed in the sidebar, grouped by tab and section
function ArfSettings:findRows(query)
    local q = query:lower()
    local out = {}
    local found = 0
    local function has(t) return type(t) == "string" and t:lower():find(q, 1, true) ~= nil end
    for ti, tab in ipairs(TABS) do
        if not tab.toolbar and tab[1] ~= "Debug" then
            local ok, rows = pcall(tab[2], self)
            if ok and type(rows) == "table" then
                local section, sectionAdded = nil, false
                for _, r in ipairs(rows) do
                    if r.kind == "section" then
                        section, sectionAdded = r, false
                    else
                        local hit = has(r.label) or has(r.tip)
                        if not hit and r.kind == "buttons" then
                            for _, b in ipairs(r.items or {}) do if has(b[1]) or has(b[3]) then hit = true end end
                        end
                        if hit and r.kind ~= "wrap" and r.kind ~= "text" then
                            if not sectionAdded then
                                local id = "find_" .. ti .. "_" .. tostring(section and section.id or "top")
                                table.insert(out, { kind = "section", id = id, label = tab[1] .. "  >  " .. (section and section.label or tab[1]), defaultOpen = true, findTab = ti })
                                self.open[id] = true
                                sectionAdded = true
                            end
                            table.insert(out, r)
                            found = found + 1
                        end
                    end
                end
            end
        end
    end
    if found == 0 then
        table.insert(out, { kind = "wrap", color = C.dim, text = function() return "Nothing matches \"" .. query .. "\". Try another word (shadow, fog, zombie, roof, distance...)." end })
    end
    self.findCount = found
    return out
end

function ArfSettings:dirty() self.needRebuild = true end

function ArfSettings:finding()
    return self.find ~= nil and str(self.find:getText()) ~= ""
end

function ArfSettings:rebuild()
    self.needRebuild = false
    if self:finding() then
        self.rows = self:findRows(str(self.find:getText()))
        if self.search then self.search:setVisible(false) end
        return
    end
    local ok, rows = pcall(TABS[self.tab][2], self)
    self.rows = ok and rows or { { kind = "wrap", color = C.warn, text = function() return "could not build this tab: " .. tostring(rows) end } }
    for _, r in ipairs(self.rows) do
        if r.kind == "section" and self.open[r.id] == nil then self.open[r.id] = r.defaultOpen end
    end
    ArfSettings.openState = self.open
    if self.search then self.search:setVisible(TABS[self.tab].toolbar == true) end
end

-- word wrap to a width
local function wrap(text, width)
    local lines, line = {}, ""
    local tm = getTextManager()
    for word in tostring(text):gmatch("%S+") do
        local test = line == "" and word or (line .. " " .. word)
        if tm:MeasureStringX(FONT, test) > width and line ~= "" then
            table.insert(lines, line)
            line = word
        else
            line = test
        end
    end
    if line ~= "" then table.insert(lines, line) end
    return lines
end

local function fit(s, width)
    s = tostring(s or "")
    local tm = getTextManager()
    if tm:MeasureStringX(FONT, s) <= width then return s end
    while #s > 3 and tm:MeasureStringX(FONT, s .. "...") > width do s = s:sub(1, #s - 1) end
    return s .. "..."
end

local function fontH() return getTextManager():getFontHeight(FONT) + 1 end
local function titleH() return getTextManager():getFontHeight(TITLEFONT) + 1 end

-- visible rows with their y (content space) and heights
function ArfSettings:doLayout()
    local out = {}
    local y = 0
    local visible = true
    local _, _, aw = self:area()
    local inner = aw - 14
    for _, r in ipairs(self.rows) do
        if r.kind == "section" then
            table.insert(out, { row = r, y = y, h = ROWH + 4 })
            y = y + ROWH + 10
            visible = self.open[r.id] == true
        elseif visible then
            local h = ROWH
            if r.kind == "wrap" then
                local ok, t = pcall(r.text)
                r.lines = wrap(ok and t or "", inner - 8)
                h = #r.lines * fontH() + 4
                if #r.lines == 0 then h = 0 end
            elseif r.kind == "sep" then h = 8
            elseif r.kind == "perf" then h = 64
            elseif r.kind == "hero" then h = 72
            elseif r.kind == "banner" then h = math.min(190, math.floor(inner / 3.2))
            elseif r.kind == "styles" then h = math.floor((inner - 24) / 3 * 9 / 16) + 104
            elseif r.kind == "actions" then h = 70
            elseif r.kind == "news" then
                local n = r.news
                r.banner = math.min(150, math.floor(inner / 4))
                r.wrapped = {}
                h = r.banner + titleH() + 22
                for i, item in ipairs(n.items or {}) do
                    r.wrapped[i] = wrap(item, inner - 150)
                    h = h + #r.wrapped[i] * fontH() + 8
                end
                h = h + 10
            elseif r.kind == "pc" then h = 70
            elseif r.kind == "mem" then h = 110
            elseif r.kind == "sprite" then h = 58
            elseif r.kind == "pack" then
                r.lines = wrap(r.pack.desc ~= "" and r.pack.desc or "No description.", inner - 70)
                while #r.lines > 3 do table.remove(r.lines) end
                h = 26 + #r.lines * fontH() + 18
            elseif r.kind == "buttons" or r.kind == "chips" then h = ROWH + 2
            end
            if h > 0 then
                table.insert(out, { row = r, y = y, h = h })
                y = y + h + 6
            end
        end
    end
    self.layout = out
    self.contentH = y
end

local function interactive(r)
    return r.kind ~= "text" and r.kind ~= "wrap" and r.kind ~= "sep" and r.kind ~= "perf" and r.kind ~= "hero" and r.kind ~= "pc" and r.kind ~= "mem"
        and r.kind ~= "banner" and r.kind ~= "styles" and r.kind ~= "actions" and r.kind ~= "news"
end

-- geometry of the content area
function ArfSettings:area()
    local top = TITLEH + 12
    if TABS[self.tab] and TABS[self.tab].toolbar and not self:finding() then top = top + TOOLH end
    local left = SIDEW + PAD
    return left, top, self.width - left - PAD, self.height - top - 46
end

-- ---------------------------------------------------------------- drawing helpers

function ArfSettings:rect(x, y, w, h, c, a) self:drawRect(x, y, w, h, (a or 1) * c[4], c[1], c[2], c[3]) end
function ArfSettings:border(x, y, w, h, c) self:drawRectBorder(x, y, w, h, c[4], c[1], c[2], c[3]) end
function ArfSettings:text(s, x, y, c, font) self:drawText(s, x, y, c[1], c[2], c[3], c[4] * (self.alpha or 1), font or FONT) end
function ArfSettings:textRight(s, x, y, c) self:drawTextRight(s, x, y, c[1], c[2], c[3], c[4] * (self.alpha or 1), FONT) end
function ArfSettings:textCentre(s, x, y, c) self:drawTextCentre(s, x, y, c[1], c[2], c[3], c[4] * (self.alpha or 1), FONT) end
-- triangle: down (open) or right (closed), drawn from thin rects
function ArfSettings:tri(x, y, down, c)
    for i = 0, 4 do
        if down then self:drawRect(x + i, y + i, 9 - i * 2, 1, c[4], c[1], c[2], c[3])
        else self:drawRect(x + i, y + i, 1, 9 - i * 2, c[4], c[1], c[2], c[3]) end
    end
end
function ArfSettings:hot(x, y, w, h)
    if self.dropdown or self.capture then return false end
    local mx, my = self:getMouseX(), self:getMouseY()
    return mx >= x and mx < x + w and my >= y and my < y + h
end
-- a rectangle with rounded corners (radius r), from horizontal strips
function ArfSettings:round(x, y, w, h, r, c, a)
    a = (a or 1) * c[4]
    if themeId == "zomboid" then r = 0 end
    r = math.min(r, math.floor(h / 2), math.floor(w / 2))
    if r <= 0 then self:drawRect(x, y, w, h, a, c[1], c[2], c[3]) return end
    self:drawRect(x, y + r, w, h - 2 * r, a, c[1], c[2], c[3])
    for i = 0, r - 1 do
        local d = r - i - 0.5
        local inset = math.floor(r - math.sqrt(math.max(0, r * r - d * d)) + 0.5)
        self:drawRect(x + inset, y + i, w - 2 * inset, 1, a, c[1], c[2], c[3])
        self:drawRect(x + inset, y + h - 1 - i, w - 2 * inset, 1, a, c[1], c[2], c[3])
    end
end
-- a pill-ish box: rounded fill with a faint lighter edge on top
function ArfSettings:pill(x, y, w, h, c, a)
    local glass = themeId == "glass"
    self:round(x, y, w, h, glass and math.floor(h / 2) or 5, c, a)
    self:drawRect(x + (glass and 8 or 4), y, w - (glass and 16 or 8), 1, (glass and 0.35 or 0.08) * (a or 1), 1, 1, 1)
end
-- on/off switch; r.anim eases between the two
function ArfSettings:switch(r, x, y, on)
    r.anim = r.anim or (on and 1 or 0)
    r.anim = r.anim + ((on and 1 or 0) - r.anim) * 0.35
    local t = r.anim
    local w, h = 34, 16
    local c = { C.off[1] + (C.accentDim[1] - C.off[1]) * t, C.off[2] + (C.accentDim[2] - C.off[2]) * t, C.off[3] + (C.accentDim[3] - C.off[3]) * t, 1 }
    self:round(x, y, w, h, 8, c, self.alpha)
    self:round(x + 2 + t * (w - 16), y + 2, 12, h - 4, 6, t > 0.5 and C.text or C.dim, self.alpha)
end
function ArfSettings:button(label, x, y, h, fn, tip, accent)
    local bw = getTextManager():MeasureStringX(FONT, label) + 18
    local hot = self:hot(x, y, bw, h)
    if hot and tip and tip ~= "" then self.tipRow = { tip = tip } end
    self:pill(x, y, bw, h, hot and C.buttonHot or (accent and C.accentDim or C.button), self.alpha)
    self:text(label, x + 9, y + math.floor((h - fontH()) / 2), C.text)
    table.insert(self.hits, { x, y, bw, h, fn })
    return bw
end

-- ---------------------------------------------------------------- frame

function ArfSettings:prerender()
    if self.needRebuild then self:rebuild() end
    local anim = str(ccall("setting", "ui.anim")) ~= "0"
    local k = clamp((now() - self.openAt) / (anim and 260 or 1), 0, 1)
    k = 1 - (1 - k) * (1 - k) * (1 - k)
    if self.closingAt then
        local kc = clamp((now() - self.closingAt) / (anim and 150 or 1), 0, 1)
        if kc >= 1 then self.closeDone = true end
        k = k * (1 - kc)
        self:setY(self.closeY - math.floor(kc * 12))
    elseif k < 1 then
        self.baseY = self.baseY or self:getY()
        self:setY(self.baseY + math.floor((1 - k) * 22))
        self.slid = true
    elseif self.slid then
        self:setY(self.baseY)
        self.slid = false
    end
    self.alpha = k
    -- live performance samples
    if now() - self.perfAt > 250 then
        self.perfAt = now()
        local t = str(call("timing"))
        local fps = tonumber(t:match("^(%d+) FPS")) or 0
        local gpu = tonumber(t:match("ARF GPU ([%d%.]+) ms")) or 0
        table.insert(self.perf, { fps, gpu })
        if #self.perf > 80 then table.remove(self.perf, 1) end
    end
    -- the sidebar search: rebuild a moment after typing stops
    if self.find then
        local t = str(self.find:getText())
        if t ~= (ArfSettings.findText or "") then ArfSettings.findText = t; self.findAt = now() end
        if self.findAt and now() - self.findAt > 200 then self.findAt = nil; self.scroll = 0; self.scrollTarget = 0; self:rebuild() end
    end
    -- Sprites: follow the search box, and refresh the list while the mouse is away from the window
    if TABS[self.tab].toolbar and not self:finding() then
        local v = ArfSettings.spriteView
        if self.search then
            local s = str(self.search:getText())
            if s ~= v.filter then v.filter = s; self.typedAt = now() end
            if self.typedAt and now() - self.typedAt > 180 then self.typedAt = nil; self:rebuild() end
        end
        if now() - (self.listAt or 0) > 1500 then
            self.listAt = now()
            local ver = tonumber(ccall("unassignedVersion")) or 0
            local mx, my = self:getMouseX(), self:getMouseY()
            local inside = mx >= 0 and my >= 0 and mx < self.width and my < self.height
            if ver ~= self.listVersion and not inside and not self.dropdown then
                self.listVersion = ver
                self:rebuild()
            end
        end
    end
    self:doLayout()
    -- smooth scrolling
    local _, _, _, ah = self:area()
    local maxScroll = math.max(0, (self.contentH or 0) - ah)
    self.scrollTarget = clamp(self.scrollTarget or 0, 0, maxScroll)
    self.scroll = self.scroll + (self.scrollTarget - self.scroll) * 0.35
    if math.abs(self.scrollTarget - self.scroll) < 0.5 then self.scroll = self.scrollTarget end

    -- a soft shadow, then the window and title bar
    for i = 1, 4 do self:round(-i * 2 + 4, -i * 2 + 6, self.width + i * 4 - 8, self.height + i * 4 - 8, 10, { 0, 0, 0, 0.07 }, k) end
    k = k * menuOpacity
    self.alpha = k
    local glass = themeId == "glass"
    self:round(0, 0, self.width, self.height, glass and 18 or 9, C.bg, k)
    if glass then
        -- liquid glass: a soft light falling from the top, a cool tint low down, a bright rim
        for i = 0, 23 do
            self:drawRect(2, 2 + i * 6, self.width - 4, 6, k * 0.07 * (1 - i / 24), 1, 1, 1)
        end
        for i = 0, 11 do
            local y = self.height - 2 - (i + 1) * 10
            self:drawRect(2, y, self.width - 4, 10, k * 0.035 * (1 - i / 12), 0.45, 0.70, 1)
        end
        self:drawRect(18, 1, self.width - 36, 1, k * 0.55, 1, 1, 1)
        self:drawRect(18, self.height - 2, self.width - 36, 1, k * 0.14, 1, 1, 1)
        self:drawRect(1, 18, 1, self.height - 36, k * 0.22, 1, 1, 1)
        self:drawRect(self.width - 2, 18, 1, self.height - 36, k * 0.12, 1, 1, 1)
    end
    self:round(0, 0, self.width, TITLEH + 2, glass and 18 or 9, C.title, k)
    self:rect(0, TITLEH - 6, self.width, 8, C.title, k)
    -- Blender-rendered art (cairn-build/blender/menu/menu_art.py): the stone cairn behind the
    -- content area, faint, and the emblem in the title bar
    CairnArt = CairnArt or { bg = getTexture("media/textures/cairn/ui/cairn_panel_bg.png"), emblem = getTexture("media/textures/cairn/ui/cairn_emblem.png") }
    CairnArt.banner = CairnArt.banner or getTexture("media/textures/cairn/ui/cairn_banner.png") or false
    local flat = themeId == "zomboid"
    if flat then
        -- the game's windows: a plain frame, no picture behind the title or the content
        self:drawRectBorder(0, 0, self.width, self.height, k * C.border[4], C.border[1], C.border[2], C.border[3])
        self:drawRectBorder(1, 1, self.width - 2, self.height - 2, k * 0.25, 0, 0, 0)
    end
    if CairnArt.banner and not glass and not flat then
        -- dusk ridge with cairns (cairn-build/blender/menu/banner.py), behind the title
        self:drawTextureScaled(CairnArt.banner, 0, 0, self.width, TITLEH, k * 0.95, 1, 1, 1)
        for i = 0, 5 do self:drawRect(0, i * 4, self.width, 4, k * 0.12 * (1 - i / 6), 0, 0, 0) end
    end
    if CairnArt.bg and not glass and not flat then
        local bw = self.width - SIDEW
        self:drawTextureScaled(CairnArt.bg, SIDEW, TITLEH + 2, bw, math.min(self.height - TITLEH - 48, bw / 2), k * 0.3, 1, 1, 1)
    end
    -- an accent line under the title that fades out to the right
    for i = 0, 7 do self:drawRect(math.floor(self.width * i / 8), TITLEH, math.ceil(self.width / 8), 2, k * (1 - i / 8) * 0.9, C.accent[1], C.accent[2], C.accent[3]) end
    local titleY = math.floor((TITLEH - getTextManager():getFontHeight(TITLEFONT)) / 2)
    local tx0 = 30
    if CairnArt and CairnArt.emblem then
        self:drawTextureScaled(CairnArt.emblem, 8, 4, TITLEH - 8, TITLEH - 8, k, 1, 1, 1)
        tx0 = TITLEH + 4
    else
        self:round(14, 12, 8, TITLEH - 24, 3, C.accent, k)
    end
    self:text("CAIRN", tx0, titleY, C.text, TITLEFONT)
    local tx = tx0 + getTextManager():MeasureStringX(TITLEFONT, "CAIRN")
    self:text("360", tx, titleY, C.accent, TITLEFONT)
    tx = tx + getTextManager():MeasureStringX(TITLEFONT, "360") + 12
    self:text("by AtomicHD  " .. str(ccall("version")), tx, math.floor((TITLEH - fontH()) / 2), C.faint)
    local cx = self.width - 24
    local closeHot = self:hot(cx - 8, 10, 28, 28)
    if closeHot then self:round(cx - 8, 10, 28, 28, 6, C.headerHot) end
    self:textCentre("x", cx + 6, math.floor((TITLEH - fontH()) / 2), closeHot and C.focus or C.dim)

    -- the sidebar: search, then the tabs (a bar slides to the open one)
    self:rect(0, TITLEH + 2, SIDEW - 2, self.height - TITLEH - 48, C.title, k)
    self:rect(SIDEW - 2, TITLEH + 2, 1, self.height - TITLEH - 48, C.border, k * 0.5)
    if self.find then
        self.find:setX(PAD)
        self.find:setY(TITLEH + 12)
        self.find:setWidth(SIDEW - PAD * 2)
        if str(self.find:getText()) == "" then self:text("Search", PAD + 6, TITLEH + 15, C.faint) end
    end
    local ty = TITLEH + 44
    local finding = self:finding()
    self.tabRects = {}
    -- the tabs in their groups; with too little room the lines under the names go
    local groups, last = 0, nil
    for _, t in ipairs(TABS) do if t.group ~= last then groups = groups + 1; last = t.group end end
    local room = self.height - 46 - ty - 8
    local rowH = SIDEROW
    if #TABS * rowH + groups * GROUPH > room then rowH = 24 end
    local groupH = (#TABS * rowH + groups * GROUPH > room) and 4 or GROUPH
    last = nil
    for i, t in ipairs(TABS) do
        if t.group ~= last then
            last = t.group
            if groupH >= GROUPH and t.group then self:text(t.group, 16, ty + 3, C.faint) end
            ty = ty + groupH
        end
        local hot = self:hot(4, ty, SIDEW - 10, rowH - 4)
        local on = i == self.tab and not finding
        if on or hot then self:round(6, ty, SIDEW - 14, rowH - 4, 6, on and C.tabOn or C.tabHot, k) end
        -- each tab's 3D icon, rendered in Blender (cairn-build/blender/menu/diorama.py)
        local tx = 18
        if t.icon then
            t.tex = t.tex == nil and (getTexture("media/textures/cairn/ui/tab_" .. t.icon .. ".png") or false) or t.tex
            if t.tex then
                local isz = math.min(rowH - 8, 30)
                self:drawTextureScaled(t.tex, 14, ty + math.floor((rowH - 4 - isz) / 2), isz, isz, (on or hot) and k or k * 0.75, 1, 1, 1)
                tx = 14 + isz + 8
            end
        end
        self:text(fit(t[1], SIDEW - tx - 12), tx, ty + (rowH >= SIDEROW and 4 or 3), on and C.text or (hot and C.text or C.dim))
        if t.sub and rowH >= SIDEROW then self:text(fit(t.sub, SIDEW - tx - 12), tx, ty + 19, on and C.dim or C.faint) end
        self.tabRects[i] = { 4, ty, SIDEW - 10, rowH - 4 }
        ty = ty + rowH
    end
    local want = self.tabRects[self.tab]
    if want and not finding then
        self.ulY = self.ulY and (self.ulY + (want[2] - self.ulY) * 0.3) or want[2]
        self:round(6, self.ulY + 4, 4, want[4] - 8, 2, C.accent, k)
    end
    if finding then
        self:text((self.findCount or 0) .. " settings found", 18, ty + 6, C.accent)
        self:text("clear the search to go back", 18, ty + 21, C.faint)
    end

    -- Sprites toolbar: search
    if TABS[self.tab].toolbar and not finding then
        local by = TITLEH + 9
        local bx = SIDEW + PAD
        self:text("Search", bx + 4, by + 3, C.dim)
        if self.search then
            self.search:setX(bx + 60)
            self.search:setY(by)
            self.search:setWidth(math.min(260, self.width - SIDEW - 320))
        end
        local near = tonumber(ccall("unassignedCount", true)) or 0
        local all = tonumber(ccall("unassignedCount", false)) or 0
        self:textRight(near .. " around you  |  " .. all .. " seen", self.width - PAD - 4, by + 3, C.faint)
    end
end

-- the title bar's view switch and live frame rate (the experimental views show once switched on)
function ArfSettings:drawViewSwitch()
    self.headerHits = {}
    local views = { { "iso", "Iso" }, { "off", "Off" } }
    local tm = getTextManager()
    local total = 0
    for _, v in ipairs(views) do v.w = tm:MeasureStringX(FONT, v[2]) + 22; total = total + v.w end
    local h = 28
    local y = math.floor((TITLEH - h) / 2)
    local x = self.width - 44 - total
    self:round(x - 3, y - 3, total + 6, h + 6, 8, C.frame, self.alpha)
    local mode = str(ccall("mode"))
    for _, v in ipairs(views) do
        local on = mode == v[1] or (v[1] == "overview" and mode == "third")
        local hot = self:hot(x, y, v.w, h)
        if on or hot then self:round(x, y, v.w, h, 6, on and C.accentDim or C.frameHot, self.alpha) end
        self:textCentre(v[2], x + v.w / 2, y + math.floor((h - fontH()) / 2), (on or hot) and C.text or C.dim)
        table.insert(self.headerHits, { x, y, v.w, h, function() ccall("setMode", v[1]) end })
        x = x + v.w
    end
    local last = self.perf[#self.perf]
    local right = self.width - 54 - total - 8
    if last and last[1] > 0 then
        self:textRight(last[1] .. " FPS", right, y + math.floor((h - fontH()) / 2), last[1] >= 50 and C.good or (last[1] >= 30 and C.dim or C.warn))
    end
    -- "Support the creator": AtomicHD's YouTube channel, left of the frame rate
    local label = "Support the creator"
    local sw = tm:MeasureStringX(FONT, label) + 26
    local sx = right - tm:MeasureStringX(FONT, "000 FPS") - 18 - sw
    local shot = self:hot(sx, y, sw, h)
    if shot then self:round(sx, y, sw, h, 6, C.headerHot, self.alpha) end
    self:text(label, sx + 13, y + math.floor((h - fontH()) / 2), shot and C.text or C.dim)
    table.insert(self.headerHits, { sx, y, sw, h, function() if CairnSupport then CairnSupport.open() end end })
end

function ArfSettings:render()
    if str(ccall("setting", "ui.anim")) ~= "0" then
        -- a tab's page fades in when you switch to it
        local ta = clamp((now() - (self.tabAt or 0)) / 170, 0, 1)
        self.alpha = (self.alpha or 1) * (0.2 + 0.8 * ta)
    end
    local ax, ay, aw, ah = self:area()
    local maxScroll = math.max(0, (self.contentH or 0) - ah)
    self:setStencilRect(ax, ay, aw, ah)
    self.hits = {}
    self.tipRow = nil
    self.preview = nil
    local focusRow = self:focusRow()
    -- each open section sits on a card
    local cardTop, cardBottom = nil, nil
    local function card()
        if cardTop and cardBottom and cardBottom > cardTop then
            local t, b = ay + cardTop - self.scroll, ay + cardBottom - self.scroll
            if b >= ay and t <= ay + ah then self:round(ax - 4, t, aw - 4, b - t, 6, C.card, self.alpha) end
        end
        cardTop, cardBottom = nil, nil
    end
    for _, L in ipairs(self.layout) do
        if L.row.kind == "section" then
            card()
            if self.open[L.row.id] == true then cardTop = L.y; cardBottom = L.y + L.h end
        elseif cardTop then
            cardBottom = L.y + L.h + 6
        end
    end
    card()
    for _, L in ipairs(self.layout) do
        local r, y = L.row, ay + L.y - self.scroll
        if y + L.h >= ay and y <= ay + ah then
            self:drawRow(r, ax, y, aw - 12, L.h, r == focusRow)
        end
    end
    self:clearStencilRect()
    -- the hits only count inside the content area
    local kept = {}
    for _, hit in ipairs(self.hits) do
        if hit[2] + hit[4] > ay and hit[2] < ay + ah then table.insert(kept, hit) end
    end
    self.hits = kept
    self:drawViewSwitch()
    -- scrollbar
    self.sb = nil
    if maxScroll > 0 then
        local bh = math.max(30, ah * ah / self.contentH)
        local by = ay + (ah - bh) * (self.scroll / maxScroll)
        local hot = self:hot(ax + aw - 8, ay, 8, ah) or self.sbDrag
        self:rect(ax + aw - 6, ay, 6, ah, C.frame, 0.7)
        self:rect(ax + aw - 6, by, 6, bh, hot and C.accent or C.accentDim, 0.9)
        self.sb = { ax + aw - 10, ay, 10, ah, bh, maxScroll }
    end
    -- footer: a message, the tooltip, or the hint
    local fy = self.height - 40
    self:rect(PAD, fy - 6, self.width - PAD * 2, 1, C.border, 0.6)
    local tip = self.tipRow and self.tipRow.tip
    if self.toastMsg and now() - (self.toastAt or 0) < 4000 then
        local lines = wrap(self.toastMsg, self.width - PAD * 2 - 8)
        self:round(2, fy - 2, 4, 32, 2, self.toastColor or C.good)
        self:text(lines[1] or "", PAD, fy, self.toastColor or C.good)
        if lines[2] then self:text(lines[2] .. (lines[3] and " ..." or ""), PAD, fy + 15, self.toastColor or C.good) end
    elseif tip and tip ~= "" then
        if self.tipRow.def ~= nil and modified(self.tipRow) then tip = tip .. "  [Changed - right-click to reset]" end
        local lines = wrap(tip, self.width - PAD * 2)
        self:text(lines[1] or "", PAD, fy, C.dim)
        if lines[2] then self:text(lines[2] .. (lines[3] and " ..." or ""), PAD, fy + 15, C.dim) end
    else
        self:text("Hover anything to see what it does. Right-click a changed setting (dot) to reset it.  Hold F7 or Shift+F7 to close.", PAD, fy, C.faint)
        self:text("Wheel scrolls  |  drag the title to move, the corner to resize  |  controller: D-pad, A, LB/RB tab, B closes", PAD, fy + 15, C.faint)
    end
    -- big picture of the sprite under the mouse
    if self.preview then self:drawPreview(self.preview) end
    -- open dropdown on top
    if self.dropdown then self:drawDropdown() end
    -- resize grip in the bottom-right corner
    local gHot = self:hot(self.width - 16, self.height - 16, 16, 16) or self.resizing
    for i = 0, 2 do
        local o = 4 + i * 4
        self:drawRect(self.width - o - 1, self.height - 4, o, 1, gHot and 0.9 or 0.4, C.accent[1], C.accent[2], C.accent[3])
        self:drawRect(self.width - 4, self.height - o - 1, 1, o, gHot and 0.9 or 0.4, C.accent[1], C.accent[2], C.accent[3])
    end
    if self.capture then
        self:rect(0, 0, self.width, self.height, { 0, 0, 0, 0.6 })
        self:textCentre("Press a key for: " .. self.capture.label .. "   (Escape cancels)", self.width / 2, self.height / 2 - 8, C.warn)
    end
end

function ArfSettings:focusRow()
    if not self.joypadFocused then return nil end
    local n = 0
    for _, L in ipairs(self.layout) do
        if interactive(L.row) then
            n = n + 1
            if n == self.focus then return L.row end
        end
    end
    return nil
end

-- a small dot after a label when the setting is away from its default
-- a copper "NEW" tag after the label of a setting added in this version
function ArfSettings:newTag(r, lx, label, ty)
    do return end  -- no badges: the What's new page lists what changed
    local x = lx + getTextManager():MeasureStringX(FONT, label) + 8
    self:round(x, ty, 30, fontH(), 4, C.accentDim, self.alpha)
    self:textCentre("NEW", x + 15, ty, C.text)
end
function ArfSettings:modDot(r, lx, label, ty)
    if not modified(r) then return end
    local dx = lx + getTextManager():MeasureStringX(FONT, label) + 7
    self:rect(dx, ty + math.floor(fontH() / 2) - 2, 5, 5, C.season, self.alpha)
end

-- the label sits on the left, its control takes the right 46%
function ArfSettings:drawRow(r, x, y, w, h, focused)
    local cw = math.floor(w * 0.46)
    local lx = x + 10
    local labelW = w - cw - 30
    local rowX = x
    x = x + w - cw - 8   -- controls sit on the right, labels on the left
    local hotRow = self:hot(rowX, y, w, h)
    local ty = y + math.floor((h - fontH()) / 2)
    if hotRow and r.tip then self.tipRow = r end
    if hotRow and interactive(r) and r.kind ~= "section" then self:rect(rowX - 4, y - 1, w + 8, h + 2, C.rowHot) end
    if focused then self:border(rowX - 4, y - 1, w + 8, h + 2, C.focus) if r.tip then self.tipRow = r end end
    if r.kind == "section" then
        local x = rowX
        local open = self.open[r.id] == true
        self:round(x - 4, y, w + 8, h, 6, hotRow and C.headerHot or C.header, self.alpha)
        self:round(x + 2, y + 6, 3, h - 12, 1, open and C.accent or C.accentDim, self.alpha)
        self:tri(x + 13, y + math.floor((h - (open and 5 or 9)) / 2), open, open and C.accent or C.dim)
        self:text(r.label, x + 29, ty, open and C.text or C.dim)
        table.insert(self.hits, { x, y, w, h, function() self.open[r.id] = not open end })
    elseif r.kind == "check" then
        local on = r.get() == true
        self:switch(r, x + cw - 34, y + math.floor((h - 16) / 2), on)
        local label = fit(r.label, w - 70)
        self:text(label, lx, ty, on and C.text or C.dim)
        self:modDot(r, lx, label, ty)
        self:newTag(r, lx, label, ty)
        table.insert(self.hits, { rowX, y, w, h, function() r.set(not on) end })
    elseif r.kind == "slider" then
        local v = r.pending or r.get()
        local t = clamp((v - r.min) / math.max(1e-6, r.max - r.min), 0, 1)
        local tw = cw - 52
        local hot = self:hot(x, y, cw, h) or (self.dragging and self.dragging.row == r)
        local my = y + math.floor(h / 2)
        self:round(x, my - 3, tw, 6, 3, C.frame, self.alpha)
        if t > 0 then self:round(x, my - 3, math.max(6, t * tw), 6, 3, hot and C.accent or C.accentDim, self.alpha) end
        self:round(x + t * (tw - 14), my - 7, 14, 14, 7, hot and C.accent or C.accentDim, self.alpha)
        self:round(x + t * (tw - 14) + 3, my - 4, 8, 8, 4, hot and C.text or C.title, self.alpha)
        self:pill(x + tw + 6, y + 1, 46, h - 2, C.frame, self.alpha)
        self:textCentre(fmt(v, r.step), x + tw + 29, ty, C.text)
        self:text(fit(r.label, labelW), lx, ty, C.text)
        self:modDot(r, lx, fit(r.label, labelW), ty)
        self:newTag(r, lx, fit(r.label, labelW), ty)
        table.insert(self.hits, { x, y, tw, h, function() self.dragging = { row = r, x = x, w = tw } self:dragTo(self:getMouseX()) end })
    elseif r.kind == "combo" then
        local items = r.items() or {}
        local i = clamp(r.get() or 1, 1, math.max(1, #items))
        local ax = x
        if r.arrows then
            local bw = 22
            local h1 = self:hot(x, y, bw, h)
            self:pill(x, y, bw, h, h1 and C.buttonHot or C.button, self.alpha)
            self:textCentre("<", x + bw / 2, ty, C.text)
            table.insert(self.hits, { x, y, bw, h, function() if #items > 0 then r.set(((i - 2) % #items) + 1) end end })
            ax = x + bw + 2
        end
        local fw = cw - (ax - x)
        local hot = self:hot(ax, y, fw, h)
        self:pill(ax, y, fw, h, hot and C.frameHot or C.frame, self.alpha)
        self:text(fit(items[i], fw - 34), ax + 8, ty, C.text)
        self:tri(ax + fw - 17, y + math.floor((h - 5) / 2), true, hot and C.accent or C.dim)
        self:text(fit(r.label, labelW), lx, ty, C.text)
        self:modDot(r, lx, fit(r.label, labelW), ty)
        table.insert(self.hits, { ax, y, fw, h, function()
            self.dropdown = { row = r, items = items, x = ax, y = y + h, w = fw, sel = i, top = math.max(0, i - 6) }
        end })
    elseif r.kind == "buttons" then
        local bx = rowX
        for _, b in ipairs(r.items) do bx = bx + self:button(b[1], bx, y, h, b[2], b[3]) + 6 end
        r.activate = r.items[1] and r.items[1][2]
    elseif r.kind == "chips" then
        local bx = rowX
        for _, c in ipairs(r.items) do
            local on = c[2]()
            local bw = getTextManager():MeasureStringX(FONT, c[1]) + 20
            local hot = self:hot(bx, y, bw, h)
            self:pill(bx, y + 1, bw, h - 2, on and C.accentDim or (hot and C.frameHot or C.frame), self.alpha)
            if on then self:rect(bx, y + h - 3, bw, 2, C.accent, self.alpha) end
            self:text(c[1], bx + 10, ty, on and C.text or C.dim)
            table.insert(self.hits, { bx, y, bw, h, function() c[3]() self:dirty() end })
            bx = bx + bw + 4
        end
        r.activate = function()
            for n, c in ipairs(r.items) do
                if c[2]() then local nx = r.items[(n % #r.items) + 1]; nx[3]() return end
            end
            r.items[1][3]()
        end
    elseif r.kind == "key" then
        local key = getOpt(r.id, nil)
        local name = (key and key ~= 0 and Keyboard and Keyboard.getKeyName) and Keyboard.getKeyName(key) or "(none)"
        local hot = self:hot(x, y, cw, h)
        self:pill(x, y, cw, h, hot and C.frameHot or C.frame, self.alpha)
        self:textCentre(tostring(name), x + cw / 2, ty, C.text)
        self:text(fit(r.label, labelW), lx, ty, C.text)
        table.insert(self.hits, { x, y, cw, h, function() self.capture = r end })
    elseif r.kind == "text" then
        local ok, t = pcall(r.text)
        self:text(fit(ok and tostring(t) or "", w - 4), rowX + 2, ty, r.color or C.text)
    elseif r.kind == "wrap" then
        for n, line in ipairs(r.lines or {}) do self:text(line, rowX + 2, y + 2 + (n - 1) * fontH(), r.color or C.dim) end
    elseif r.kind == "sep" then
        self:rect(rowX, y + 4, w, 1, C.border)
    elseif r.kind == "perf" then
        self:drawPerf(rowX, y, w, h)
    elseif r.kind == "hero" then
        self:drawHero(rowX, y, w, h)
    elseif r.kind == "banner" then
        self:drawBanner(r, rowX, y, w, h)
    elseif r.kind == "styles" then
        self:drawStyles(rowX, y, w, h)
    elseif r.kind == "actions" then
        self:drawActions(r, rowX, y, w, h)
    elseif r.kind == "news" then
        self:drawNews(r, rowX, y, w, h)
    elseif r.kind == "pc" then
        self:drawPc(rowX, y, w, h)
    elseif r.kind == "mem" then
        self:drawMem(rowX, y, w, h)
    elseif r.kind == "pack" then
        self:drawPack(r, rowX, y, w, h, hotRow)
    elseif r.kind == "sprite" then
        self:drawSprite(r, rowX, y, w, h)
    end
end

-- a real screenshot across the top of a tab, with a line of text on its lower edge
function ArfSettings:drawBanner(r, x, y, w, h)
    local t = uiTex(r.tex)
    if not t then return end
    self:drawTextureScaled(t, x, y, w, h, self.alpha, 1, 1, 1)
    for i = 0, 9 do self:drawRect(x, y + h - (i + 1) * 5, w, 5, self.alpha * 0.07 * (10 - i), 0.02, 0.02, 0.025) end
    self:rect(x, y, w, 1, C.border)
    self:rect(x, y + h - 1, w, 1, C.border)
    if r.caption then self:text(r.caption, x + 14, y + h - titleH() - 10, C.text, TITLEFONT) end
end

-- the three styles as cards: a real screenshot, the pixel icon and name, a line, and the button
function ArfSettings:drawStyles(x, y, w, h)
    local gap = 12
    local cw = math.floor((w - gap * 2) / 3)
    local ih = math.floor(cw * 9 / 16)
    local cur = str(ccall("setting", "ui.style"))
    for i, st in ipairs(STYLES) do
        local cx = x + (i - 1) * (cw + gap)
        local on = cur == st.id
        local hot = self:hot(cx, y, cw, h)
        self:rect(cx, y, cw, h, on and C.tabOn or (hot and C.headerHot or C.panel))
        local shot = uiTex(st.shot)
        if shot then self:drawTextureScaled(shot, cx + 1, y + 1, cw - 2, ih, self.alpha * (on and 1 or (hot and 0.95 or 0.8)), 1, 1, 1) end
        self:border(cx, y, cw, h, on and C.accent or C.border)
        local icon = uiTex(st.icon)
        local ty = y + ih + 10
        if icon then self:drawTextureScaled(icon, cx + 10, ty, 32, 32, self.alpha, 1, 1, 1) end
        self:text(st.name, cx + 50, ty, on and C.accent or C.text, TITLEFONT)
        local label = on and "In use" or "Use"
        local bw = getTextManager():MeasureStringX(FONT, label) + 22
        self:text(fit(st.line, cw - 60), cx + 50, ty + titleH() + 2, C.dim)
        local bx, by, bh = cx + cw - bw - 10, y + h - 32, 22
        local bhot = not on and self:hot(bx, by, bw, bh)
        self:rect(bx, by, bw, bh, on and C.frame or (bhot and C.buttonHot or C.button))
        self:textCentre(label, bx + bw / 2, by + math.floor((bh - fontH()) / 2), on and C.faint or C.text)
        if hot then self.tipRow = { tip = st.tip } end
        if not on then table.insert(self.hits, { cx, y, cw, h, function() applyStyle(self, st) end }) end
    end
end

-- a row of square pixel-icon buttons
function ArfSettings:drawActions(r, x, y, w, h)
    local n = #r.items
    local gap = 10
    local bw = math.floor((w - gap * (n - 1)) / n)
    for i, it in ipairs(r.items) do
        local bx = x + (i - 1) * (bw + gap)
        local hot = self:hot(bx, y, bw, h)
        self:rect(bx, y, bw, h, hot and C.headerHot or C.panel)
        self:border(bx, y, bw, h, hot and C.accentDim or C.border)
        local icon = uiTex(it[1])
        if icon then self:drawTextureScaled(icon, bx + 12, y + math.floor((h - 32) / 2), 32, 32, self.alpha, 1, 1, 1) end
        self:text(fit(it[2], bw - 60), bx + 52, y + math.floor(h / 2) - fontH() + 1, C.text)
        if it[3] ~= "" then self:text(fit(it[3], bw - 60), bx + 52, y + math.floor(h / 2) + 1, C.faint) end
        if hot then self.tipRow = { tip = it[5] } end
        table.insert(self.hits, { bx, y, bw, h, it[4] })
    end
end

-- where each line of the newest update lives in this menu
local NEWS_LINKS = {
    ["1.46.1"] = { "Graphics", "Graphics" },
}
-- the newest update: the screenshot, the version, the title, numbered points with a link to each setting
function ArfSettings:drawNews(r, x, y, w, h)
    local n = r.news
    self:rect(x, y, w, h, C.panel)
    self:border(x, y, w, h, C.border)
    local bh = r.banner or 120
    local art = uiTex("shot_news")
    if art then self:drawTextureScaled(art, x + 1, y + 1, w - 2, bh, self.alpha, 1, 1, 1) end
    for i = 0, 7 do self:drawRect(x + 1, y + 1 + bh - (i + 1) * 6, w - 2, 6, self.alpha * 0.08 * (8 - i), 0.02, 0.02, 0.025) end
    local vw = getTextManager():MeasureStringX(FONT, tostring(n.version)) + 16
    self:rect(x + 12, y + 12, vw, fontH() + 6, C.bg)
    self:text(tostring(n.version), x + 20, y + 15, C.accent)
    local ty = y + bh + 10
    self:text(fit(tostring(n.title), w - 28), x + 14, ty, C.text, TITLEFONT)
    ty = ty + titleH() + 10
    local links = NEWS_LINKS[tostring(n.version)] or {}
    for i, lines in ipairs(r.wrapped or {}) do
        self:rect(x + 14, ty + 1, 18, fontH() - 1, C.frame)
        self:textCentre(tostring(i), x + 23, ty, C.dim)
        for k, line in ipairs(lines) do self:text(line, x + 42, ty + (k - 1) * fontH(), C.text) end
        local tab = links[i]
        if tab and tab ~= "Home" then
            local label = "Open " .. tab
            local lw = getTextManager():MeasureStringX(FONT, label) + 18
            local lx = x + w - lw - 14
            local lhot = self:hot(lx, ty - 2, lw, fontH() + 4)
            self:rect(lx, ty - 2, lw, fontH() + 4, lhot and C.buttonHot or C.button)
            self:textCentre(label, lx + lw / 2, ty, C.text)
            table.insert(self.hits, { lx, ty - 2, lw, fontH() + 4, function() goTab(self, tab) end })
        end
        ty = ty + #lines * fontH() + 8
    end
end

-- status card at the top of the Cairn tab
function ArfSettings:drawHero(x, y, w, h)
    self:rect(x, y, w, h, C.panel, self.alpha)
    self:rect(x, y, w, 1, C.border, self.alpha)
    local month, season, pack = seasonInfo()
    local mode = str(ccall("mode"))
    local cols = {
        { "View", VIEWS[mode] or (mode ~= "" and mode or "-"), C.accent },
        { "Season", season ~= "" and (season .. (pack ~= "" and (": " .. packName(pack)) or "")) or "-", pack ~= "" and C.season or C.text },
        { "Texture packs", str(ccall("activePacks")) ~= "" and str(ccall("activePacks")) or "none", C.text },
    }
    local last = self.perf[#self.perf]
    if last and last[1] > 0 then table.insert(cols, { "Frame rate", tostring(last[1]), last[1] >= 50 and C.good or (last[1] >= 30 and C.text or C.warn) }) end
    local cw = w / #cols
    for i, c in ipairs(cols) do
        local cx = x + (i - 1) * cw + 12
        if i > 1 then self:rect(x + (i - 1) * cw, y + 10, 1, h - 20, C.border, self.alpha) end
        self:text(c[1], cx, y + 12, C.faint)
        self:text(fit(c[2], cw - 22), cx, y + 32, c[3])
    end
end

-- live memory: the game's Java heap as a bar against its limit, the PC's RAM, and Cairn's own share
function ArfSettings:drawMem(x, y, w, h)
    self:rect(x, y, w, h, C.panel, self.alpha)
    local m = memory()
    local used, max = tonumber(m.used) or 0, tonumber(m.max) or 0
    local f = max > 0 and clamp(used / max, 0, 1) or 0
    local c = f < 0.7 and C.good or (f < 0.85 and C.season or C.warn)
    self:rect(x, y, 3, h, c, self.alpha)
    self:text("Game memory (Java heap)", x + 14, y + 8, C.faint)
    self:textRight(gb(used) .. " of " .. gb(max) .. "  (" .. math.floor(f * 100 + 0.5) .. "%)", x + w - 12, y + 8, c)
    local bx, by, bw = x + 14, y + 26, w - 26
    self:rect(bx, by, bw, 10, C.frame, self.alpha)
    self:rect(bx, by, math.floor(bw * f), 10, c, self.alpha)
    for _, mark in ipairs({ 0.7, 0.85 }) do self:rect(bx + math.floor(bw * mark), by - 2, 1, 14, C.border, self.alpha) end
    local ram, rec = tonumber(m.ram) or 0, tonumber(m.rec) or 0
    local cols = {
        { "PC memory", ram > 0 and gb(ram) or "?", C.text },
        { "Limit (-Xmx)", gb(max) .. ((rec > max + 256) and ("  ->  " .. gb(rec)) or ""), (rec > max + 256) and C.season or C.text },
        { "Collector", str(m.gc) ~= "" and str(m.gc) or "?", (str(m.gc) == "G1" or str(m.gc) == "") and C.text or C.warn },
        { "Cairn 3D world", gb(m.world) .. " video", C.text },
        { "Far world", gb((tonumber(m.cells) or 0) + (tonumber(m.lodgpu) or 0)), C.text },
    }
    local cw = (w - 14) / #cols
    for i, col in ipairs(cols) do
        local cx = x + 14 + (i - 1) * cw
        self:text(fit(col[1], cw - 8), cx, y + 46, C.faint)
        self:text(fit(col[2], cw - 8), cx, y + 46 + fontH() + 2, col[3])
    end
    self:text(fit("Marks at 70% (fine) and 85% (getting full: big saves and many mods want a higher limit).", w - 28), x + 14, y + h - fontH() - 6, C.faint)
end

-- what Cairn found out about this PC
function ArfSettings:drawPc(x, y, w, h)
    self:rect(x, y, w, h, C.panel, self.alpha)
    local info = CairnOptions and CairnOptions.pcInfo and CairnOptions.pcInfo()
    if not info then
        ccall("probePc")
        self:text("Reading the graphics card...", x + 14, y + 12, C.dim)
        self:text("(a moment after the game starts; the main menu's Scan System button does it too)", x + 14, y + 12 + fontH(), C.faint)
        return
    end
    local colors = { C.warn, C.season, C.text, C.good, C.accent }
    local c = colors[info.tier] or C.text
    self:rect(x, y, 3, h, c, self.alpha)
    self:text("Detected", x + 14, y + 10, C.faint)
    self:text(info.name, x + 14, y + 28, c, TITLEFONT)
    local tx = x + 150
    local gpu = (info.gpu or ""):gsub("/PCIe.*$", ""):gsub("/SSE2$", "")
    self:text(fit(gpu ~= "" and gpu or "Unknown graphics card", w - 160), tx, y + 10, C.text)
    local parts = {}
    if info.vram > 0 then table.insert(parts, math.floor(info.vram / 1024 + 0.5) .. " GB video memory") end
    if info.threads > 0 then table.insert(parts, info.threads .. " CPU threads") end
    if info.ram > 0 then table.insert(parts, math.floor(info.ram / 1024 + 0.5) .. " GB RAM") end
    self:text(fit(table.concat(parts, "  |  "), w - 160), tx, y + 10 + fontH(), C.dim)
    local fps = tonumber(ccall("fps")) or 0
    local tail = "score " .. info.score .. "/100, " .. info.reason
    if fps > 0 and ccall("active") then tail = tail .. "   |   3D view now: " .. fps .. " FPS" end
    self:text(fit(tail, w - 160), tx, y + 10 + fontH() * 2, C.faint)
end

function ArfSettings:drawPack(r, x, y, w, h, hot)
    local p = r.pack
    local on = r.get() == true
    local _, _, sp = seasonInfo()
    local seasonOn = sp == p.id and cget("seasonalPacks", true) == true
    self:rect(x, y, w, h, hot and C.headerHot or C.panel, self.alpha)
    self:rect(x, y, 3, h, on and C.accent or (seasonOn and C.season or C.off), self.alpha)
    self:switch(r, x + 14, y + 10, on)
    local tx = x + 60
    self:text(p.name, tx, y + 8, on and C.text or C.dim)
    local nx = tx + getTextManager():MeasureStringX(FONT, p.name) + 10
    if p.author ~= "" then self:text("by " .. p.author, nx, y + 8, C.faint) end
    -- badges on the right
    local bx = x + w - 10
    local function badge(label, c)
        local bw = getTextManager():MeasureStringX(FONT, label) + 14
        bx = bx - bw
        self:rect(bx, y + 7, bw, fontH() + 2, c, 0.22 * self.alpha)
        self:border(bx, y + 7, bw, fontH() + 2, c)
        self:text(label, bx + 7, y + 8, c)
        bx = bx - 6
    end
    if p.where ~= "" then badge(p.where, C.faint) end
    if seasonOn then badge(on and "SEASON + ON" or "SEASON", C.season)
    elseif on then badge("ON", C.accent) end
    for n, line in ipairs(r.lines or {}) do self:text(line, tx, y + 26 + (n - 1) * fontH(), C.dim) end
    local parts = {}
    if p.tiles > 0 then table.insert(parts, p.tiles .. " sprite pictures") end
    if p.mats > 0 then table.insert(parts, p.mats .. " materials") end
    if (p.models or 0) > 0 then table.insert(parts, p.models .. (p.models == 1 and " model" or " models")) end
    if (p.sprites or 0) > 0 then table.insert(parts, p.sprites .. (p.sprites == 1 and " sprite" or " sprites")) end
    if p.problem and p.problem ~= "" then
        self:text(fit("Problem: " .. p.problem, w - (tx - x) - 10), tx, y + h - fontH() - 4, C.warn)
    elseif #parts > 0 then self:text(table.concat(parts, "  |  "), tx, y + h - fontH() - 4, C.faint) end
    table.insert(self.hits, { x, y, w, h, function() r.set(not on) end })
    r.activate = function() r.set(not r.get()) end
end

-- checkerboard behind sprite pictures, so dark and see-through art both show
function ArfSettings:checker(x, y, s)
    self:rect(x, y, s, s, { 0.16, 0.18, 0.21, 1 }, self.alpha)
    local c = math.max(4, math.floor(s / 6))
    for iy = 0, math.ceil(s / c) - 1 do
        for ix = 0, math.ceil(s / c) - 1 do
            if (ix + iy) % 2 == 0 then
                self:drawRect(x + ix * c, y + iy * c, math.min(c, s - ix * c), math.min(c, s - iy * c), 0.6 * self.alpha, 0.21, 0.23, 0.27)
            end
        end
    end
end

function ArfSettings:drawSprite(r, x, y, w, h)
    local s = h - 6
    local hot = self:hot(x, y, w, h)
    self:rect(x, y, w, h, hot and C.headerHot or C.panel, self.alpha)
    self:checker(x + 3, y + 3, s)
    local tex = thumb(r.name)
    if tex then
        self:drawTextureScaledAspect(tex, x + 3, y + 3, s, s, self.alpha, 1, 1, 1)
        if self:hot(x + 3, y + 3, s, s) then self.preview = { tex = tex, name = r.name } end
    else
        self:textCentre("?", x + 3 + s / 2, y + s / 2 - 4, C.faint)
    end
    local tx = x + s + 14
    -- buttons on the right first, so the name knows how much room it has
    local by = y + math.floor((h - ROWH) / 2)
    local bx = x + w - 8
    local function rbutton(label, fn, tip, accent)
        local bw = getTextManager():MeasureStringX(FONT, label) + 18
        bx = bx - bw
        self:button(label, bx, by, ROWH, fn, tip, accent)
        bx = bx - 6
    end
    if r.assigned then
        rbutton("Undo", function() assign(r.name, "") self:dirty() end, "Remove the model you gave it.")
    else
        rbutton("PNG", function()
            local n = ccall("exportNames", r.name) or 0
            toast((n > 0 and "Saved " or "Could not save ") .. r.name .. ".png in " .. str(ccall("exportFolder")))
        end, "Save this sprite's picture for a texture pack (tiles/ layout).")
        rbutton("Give model", function()
            local list = choices()
            local labels = {}
            for _, c in ipairs(list) do table.insert(labels, choiceLabel(c)) end
            local dw = 240
            local dx = math.min(bx + 6, self.width - dw - PAD)
            self.dropdown = { row = { set = function(i) if list[i] and assign(r.name, list[i]) then self:dirty() end end },
                items = labels, x = dx, y = by + ROWH, w = dw, sel = 0, top = 0, title = "3D model for " .. r.name }
        end, "Pick a 3D model for this sprite. It shows in 3D at once and is saved for every game.", true)
    end
    local room = bx - tx - 6
    local nameHot = self:hot(tx, y + 6, math.min(room, getTextManager():MeasureStringX(FONT, r.name) + 4), fontH())
    self:text(fit(r.name, room), tx, y + 6, nameHot and C.accent or C.text)
    if nameHot then self.tipRow = { tip = "Click to copy " .. r.name } end
    table.insert(self.hits, 1, { tx, y + 4, math.min(room, getTextManager():MeasureStringX(FONT, r.name) + 4), fontH() + 4, function() copy(r.name) end })
    local sub
    if r.assigned then
        sub = "given: " .. choiceLabel(r.assigned)
        self:text(fit(sub, room), tx, y + 6 + fontH(), C.good)
    else
        sub = (r.drawn == "wall" and "flat on a wall" or "a painted box") .. "  |  " .. (r.now > 0 and (r.now .. " around you") or "not near you") .. "  |  up to " .. r.most .. " at once"
        self:text(fit(sub, room), tx, y + 6 + fontH(), C.dim)
        local names = {}
        if r.custom ~= "" then table.insert(names, r.custom) end
        if r.group ~= "" then table.insert(names, r.group) end
        if #names > 0 then self:text(fit(table.concat(names, "  /  "), room), tx, y + 6 + fontH() * 2, C.faint) end
    end
    r.activate = function() copy(r.name) end
end

function ArfSettings:drawPreview(p)
    local s = 200
    local mx, my = self:getMouseX(), self:getMouseY()
    local px = mx + 20
    if px + s + 8 > self.width then px = mx - s - 28 end
    local py = clamp(my - s / 2, TITLEH, self.height - s - 30)
    self:rect(px - 4, py - 4, s + 8, s + 26, C.bg)
    self:border(px - 4, py - 4, s + 8, s + 26, C.accentDim)
    self:checker(px, py, s)
    self:drawTextureScaledAspect(p.tex, px, py, s, s, 1, 1, 1, 1)
    self:text(fit(p.name, s), px, py + s + 4, C.text)
end

-- FPS (bars) and ARF GPU time (line) over the last 20 seconds
function ArfSettings:drawPerf(x, y, w, h)
    self:rect(x, y, w, h, C.panel, self.alpha)
    local n = #self.perf
    if n == 0 then self:text("collecting...", x + 6, y + 4, C.dim) return end
    local maxFps = 30
    for _, s in ipairs(self.perf) do maxFps = math.max(maxFps, s[1]) end
    local bw = w / 80
    for i, s in ipairs(self.perf) do
        local bh = (h - 16) * s[1] / maxFps
        self:drawRect(x + (i - 1) * bw, y + h - bh, math.max(1, bw - 1), bh, 0.45 * self.alpha, C.accent[1], C.accent[2], C.accent[3])
        local gh = math.min(h - 16, (h - 16) * s[2] / 16.7)   -- GPU ms against a 60 FPS frame
        self:drawRect(x + (i - 1) * bw, y + h - gh - 1, math.max(1, bw - 1), 2, self.alpha, C.warn[1], C.warn[2], C.warn[3])
    end
    local last = self.perf[n]
    self:text(string.format("%d FPS   ARF GPU %.2f ms", last[1], last[2]), x + 6, y + 2, C.text)
end

local DROP_ROWS = 12

function ArfSettings:drawDropdown()
    local d = self.dropdown
    local shown = math.min(#d.items, DROP_ROWS)
    local head = d.title and (ROWH + 2) or 0
    local h = shown * ROWH + head
    local y = d.y
    if y + h > self.height - 4 then y = math.max(TITLEH, d.y - ROWH - h) end
    d.drawY = y + head
    self:rect(d.x - 1, y - 1, d.w + 2, h + 2, C.bg)
    self:rect(d.x, y, d.w, h, C.panel)
    self:border(d.x - 1, y - 1, d.w + 2, h + 2, C.accentDim)
    if d.title then
        self:text(fit(d.title, d.w - 12), d.x + 6, y + 4, C.accent)
        self:rect(d.x, y + head - 2, d.w, 1, C.border)
    end
    d.top = clamp(d.top or 0, 0, math.max(0, #d.items - shown))
    local mx, my = self:getMouseX(), self:getMouseY()
    for k = 1, shown do
        local i = d.top + k
        local iy = d.drawY + (k - 1) * ROWH
        local hot = mx >= d.x and mx < d.x + d.w and my >= iy and my < iy + ROWH
        if hot or i == d.sel then self:rect(d.x + 1, iy, d.w - 2, ROWH, hot and C.buttonHot or C.accentDim, hot and 0.9 or 0.5) end
        self:text(fit(d.items[i], d.w - 16), d.x + 8, iy + 3, C.text)
    end
    if #d.items > shown then
        local sh = shown * ROWH
        local bh = math.max(16, sh * shown / #d.items)
        local by = d.drawY + (sh - bh) * (d.top / math.max(1, #d.items - shown))
        self:rect(d.x + d.w - 4, by, 3, bh, C.accent, 0.8)
    end
end

-- ---------------------------------------------------------------- mouse

function ArfSettings:dragTo(mx)
    local d = self.dragging
    if not d then return end
    local r = d.row
    local t = clamp((mx - d.x - 5) / math.max(1, d.w - 10), 0, 1)
    local v = r.min + t * (r.max - r.min)
    v = math.floor(v / r.step + 0.5) * r.step
    v = clamp(v, r.min, r.max)
    if r.deferred then
        r.pending = v          -- pack options recompile shaders: apply when the mouse is released
    elseif math.abs(v - r.get()) > r.step * 0.01 then
        r.set(v)
    end
end

function ArfSettings:commitDrag()
    local d = self.dragging
    self.dragging = nil
    if d and d.row.pending then
        local v = d.row.pending
        d.row.pending = nil
        if math.abs(v - d.row.get()) > d.row.step * 0.01 then d.row.set(v) end
        self:dirty()
    end
end

function ArfSettings:scrollbarTo(my)
    local sb = self.sb
    if not sb then return end
    local t = clamp((my - sb[2] - sb[5] / 2) / math.max(1, sb[4] - sb[5]), 0, 1)
    self.scrollTarget = t * sb[6]
    self.scroll = self.scrollTarget
end

local function uiSound(name)
    if str(ccall("setting", "ui.sounds")) == "0" then return end
    pcall(function() getSoundManager():playUISound(name) end)
end
function ArfSettings:onMouseDown(x, y)
    if self.capture then return true end
    if not self.closingAt then uiSound("UISelectListItem") end
    if self.dropdown then
        local d = self.dropdown
        local shown = math.min(#d.items, DROP_ROWS)
        if x >= d.x and x < d.x + d.w and y >= d.drawY and y < d.drawY + shown * ROWH then
            local i = d.top + math.floor((y - d.drawY) / ROWH) + 1
            self.dropdown = nil
            if d.items[i] then pcall(d.row.set, i) end
        else
            self.dropdown = nil
        end
        self:dirty()
        return true
    end
    if y < TITLEH then
        if x > self.width - 32 then self:close() return true end
        for _, hit in ipairs(self.headerHits or {}) do
            if x >= hit[1] and x < hit[1] + hit[3] and y >= hit[2] and y < hit[2] + hit[4] then pcall(hit[5]) return true end
        end
        self.moving = { x = x, y = y }
        return true
    end
    if x >= self.width - 16 and y >= self.height - 16 then
        self.resizing = { w = self.width - x, h = self.height - y }
        return true
    end
    for i, t in ipairs(self.tabRects or {}) do
        if x >= t[1] and x < t[1] + t[3] and y >= t[2] and y < t[2] + t[4] then self:setTab(i) return true end
    end
    local sb = self.sb
    if sb and x >= sb[1] and x < sb[1] + sb[3] and y >= sb[2] and y < sb[2] + sb[4] then
        self.sbDrag = true
        self:scrollbarTo(y)
        return true
    end
    for _, hit in ipairs(self.hits or {}) do
        if x >= hit[1] and x < hit[1] + hit[3] and y >= hit[2] and y < hit[2] + hit[4] then
            local ok, err = pcall(hit[5])
            if not ok then toast("That didn't work: " .. tostring(err), C.warn) end
            if not self.dragging then self:dirty() end
            return true
        end
    end
    return true
end

function ArfSettings:onMouseMove(dx, dy)
    if self.resizing then
        local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
        self:setWidth(clamp(self:getMouseX() + self.resizing.w, MINW, sw - self:getX()))
        self:setHeight(clamp(self:getMouseY() + self.resizing.h, MINH, sh - self:getY()))
    elseif self.moving then
        self:setX(self:getX() + dx)
        self:setY(self:getY() + dy)
    elseif self.sbDrag then
        self:scrollbarTo(self:getMouseY())
    elseif self.dragging then
        self:dragTo(self:getMouseX())
    end
end
function ArfSettings:onMouseMoveOutside(dx, dy) self:onMouseMove(dx, dy) end
function ArfSettings:endDrags()
    if self.moving or self.resizing then self:saveGeometry() end
    self.moving = nil; self.resizing = nil; self.sbDrag = nil
    self:commitDrag()
end
function ArfSettings:onMouseUp() self:endDrags(); return true end
function ArfSettings:onMouseUpOutside() self:endDrags() end

-- right-click a setting: back to its default
function ArfSettings:onRightMouseDown(x, y)
    if self.dropdown or self.capture then return true end
    local ax, ay, aw, ah = self:area()
    if x < ax or x >= ax + aw or y < ay or y >= ay + ah then return true end
    for _, L in ipairs(self.layout or {}) do
        local ry = ay + L.y - self.scroll
        if y >= ry and y < ry + L.h then
            local r = L.row
            if modified(r) then
                local ok = pcall(r.set, r.def)
                if ok then toast((r.label or "Setting") .. ": back to its default.") end
                self:dirty()
            end
            return true
        end
    end
    return true
end
function ArfSettings:onMouseWheel(del)
    if self.dropdown then
        self.dropdown.top = (self.dropdown.top or 0) + (del > 0 and 2 or -2)
    else
        self.scrollTarget = (self.scrollTarget or self.scroll) + del * ROWH * 3
    end
    return true
end

function ArfSettings:setTab(i)
    if self.find and str(self.find:getText()) ~= "" then pcall(function() self.find:setText("") end); ArfSettings.findText = "" end
    self.tab = ((i - 1) % #TABS) + 1
    self.tabAt = now()
    ArfSettings.lastTab = self.tab
    self.scroll = 0
    self.scrollTarget = 0
    self.focus = 1
    self.dropdown = nil
    self:rebuild()
end

-- ---------------------------------------------------------------- keyboard (key capture) and controller

function ArfSettings:onKey(key)
    if not self.capture then
        -- Escape closes the menu (when it isn't waiting for a key to bind)
        if key == Keyboard.KEY_ESCAPE then self:close() return true end
        local _, _, _, ah = self:area()
        if key == Keyboard.KEY_PRIOR then self.scrollTarget = (self.scrollTarget or 0) - ah * 0.9 return true end
        if key == Keyboard.KEY_NEXT then self.scrollTarget = (self.scrollTarget or 0) + ah * 0.9 return true end
        if key == Keyboard.KEY_HOME then self.scrollTarget = 0 return true end
        if key == Keyboard.KEY_END then self.scrollTarget = self.contentH or 0 return true end
        return false
    end
    if key ~= Keyboard.KEY_ESCAPE then setOpt(self.capture.id, key) end
    self.capture = nil
    return true
end

function ArfSettings:focusables()
    local t = {}
    for _, L in ipairs(self.layout) do if interactive(L.row) then table.insert(t, L) end end
    return t
end
function ArfSettings:moveFocus(dir)
    local f = self:focusables()
    if #f == 0 then return end
    self.focus = ((self.focus - 1 + dir) % #f) + 1
    local L = f[self.focus]
    local _, _, _, ah = self:area()
    if L.y < self.scrollTarget then self.scrollTarget = L.y elseif L.y + L.h > self.scrollTarget + ah then self.scrollTarget = L.y + L.h - ah end
end
function ArfSettings:adjust(dir)
    local L = self:focusables()[self.focus]
    if not L then return end
    local r = L.row
    if r.kind == "slider" then r.set(clamp(r.get() + dir * r.step, r.min, r.max))
    elseif r.kind == "combo" then local n = #(r.items() or {}); if n > 0 then r.set(((r.get() - 1 + dir) % n) + 1) end
    elseif r.kind == "check" or r.kind == "pack" then r.set(not r.get())
    elseif r.kind == "section" then self.open[r.id] = dir > 0 end
    self:dirty()
end
function ArfSettings:activate()
    local L = self:focusables()[self.focus]
    if not L then return end
    local r = L.row
    if r.kind == "section" then self.open[r.id] = not self.open[r.id]
    elseif r.kind == "check" then r.set(not r.get())
    elseif r.kind == "combo" then self:adjust(1) return
    elseif (r.kind == "buttons" or r.kind == "chips" or r.kind == "pack" or r.kind == "sprite") and r.activate then pcall(r.activate)
    elseif r.kind == "key" then self.capture = r end
    self:dirty()
end
function ArfSettings:onJoypadDirUp() self:moveFocus(-1) end
function ArfSettings:onJoypadDirDown() self:moveFocus(1) end
function ArfSettings:onJoypadDirLeft() self:adjust(-1) end
function ArfSettings:onJoypadDirRight() self:adjust(1) end
function ArfSettings:onJoypadDown(button)
    if not Joypad then return end
    if button == Joypad.AButton then self:activate()
    elseif button == Joypad.BButton then self:close()
    elseif button == Joypad.LBumper then self:setTab(self.tab - 1)
    elseif button == Joypad.RBumper then self:setTab(self.tab + 1) end
end

-- ---------------------------------------------------------------- open / close

-- closing fades the window out first; the tick below removes it
function ArfSettings:close()
    if self.closingAt then return end
    if str(ccall("setting", "ui.anim")) == "0" then self:closeNow() return end
    if self.slid then self:setY(self.baseY); self.slid = false end
    self.closingAt = now()
    self.closeY = self:getY()
    uiSound("UIActivateButton")
end
function ArfSettings:closeNow()
    if self.closeY then self:setY(self.closeY) end
    pcall(function() PZAPI.ModOptions:save() end)
    pcall(function() self:saveGeometry() end)
    if str(ccall("setting", "look.compare")) ~= "" then ccall("setSetting", "look.compare", "") end
    saveAt = nil
    self:removeFromUIManager()
    if self.joypadPlayer then pcall(function() setJoypadFocus(self.joypadPlayer, nil) end) end
    ArfSettings.instance = nil
end

function ArfSettings.toggle(tab)
    if ArfSettings.instance then ArfSettings.instance:close() return end
    if tab then ArfSettings.lastTab = tab end
    local w = ArfSettings:new()
    w:initialise()
    w:addToUIManager()
    w:setAlwaysOnTop(true)
    ArfSettings.instance = w
    uiSound("UIActivateButton")
    pcall(function()
        local player = getPlayer()
        if player and player:getJoypadBind() ~= -1 then
            w.joypadPlayer = player:getPlayerNum()
            w.joypadFocused = true
            setJoypadFocus(w.joypadPlayer, w)
        end
    end)
end

-- the menu's theme is shared with the title-screen card (CairnMainMenu reads it when it draws)
CairnMenuTheme = C
pcall(function() applyTheme(savedTheme()) end)

-- key capture needs raw key presses
Events.OnKeyPressed.Add(function(key)
    if ArfSettings.instance then ArfSettings.instance:onKey(key) end
end)

-- saves Options > Mods shortly after the last change, while the window is open or not
Events.OnTick.Add(flushSave)
Events.OnTick.Add(function()
    local w = ArfSettings.instance
    if w and w.closeDone then w:closeNow() end
end)

-- this window replaces the old pack panel everywhere (the key in Keys, the Shaders button, the controller menu)
ARF_classicPanel = ARF_panel
function ARF_panel()
    if ArfSettings.instance and ArfSettings.instance.capture then return end
    ArfSettings.toggle()
end

-- console: Cairn_menu() or Cairn_menu("Sprites")
function Cairn_menu(tab)
    local n = nil
    if type(tab) == "number" then n = tab
    elseif type(tab) == "string" then
        for i, t in ipairs(TABS) do if t[1]:lower() == tab:lower() then n = i end end
    end
    if ArfSettings.instance and n then ArfSettings.instance:setTab(n) return end
    ArfSettings.toggle(n)
end

-- the custom maps folder (the Cairn Maps mod) exists from the first start, so the game's mod list knows it
Events.OnGameBoot.Add(function()
    pcall(function() if CairnAPI and CairnAPI.mapsFolder then CairnAPI.mapsFolder() end end)
end)
