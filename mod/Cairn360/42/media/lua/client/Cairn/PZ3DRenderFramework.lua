-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Atomics Render Framework (ARF) 1.0 - the render engine of ATOMICSTEXTURES3D
    Mod Author: AtomicHD (aka ZED) - youtube.com/atomichd

    ARF runs inside the 3D view (needs ZombieBuddy, like the rest of ATOMICSTEXTURES3D):
      - PBR lighting in the world shaders: GGX specular, metal/rough materials, wet ground in rain,
        on top of PZ3D's sun, lamp, torch and shadow lighting
      - an HDR scene buffer with bloom, tonemapping and FXAA (ARF's default look)
      - shader packs: ARF packs (a folder or .zip with a pack.json) and Minecraft (Iris/OptiFine) packs both go
        in Zomboid/shaderpacks. Pick and tune them in the ARF panel: the Shaders button at the top of the
        screen, or F10. Format: Zomboid/shaderpacks/ARF_PACK_FORMAT.md. The old AtomicsShaders picker is gone.

    Console: ARF_status()   ARF_reload()   ARF_panel()   ARF_installExample()
]]
require "PZAPI/ModOptions"
require "ISUI/ISCollapsableWindow"
require "ISUI/ISButton"
require "ISUI/ISUIElement"

PZ3DRenderFramework = PZ3DRenderFramework or {}
local ARF = PZ3DRenderFramework
ARF.MOD_ID = "AtomicsARF"
ARF.options = nil

ARF.LUA_BUILD = "cairn 2026-12-04 11:50"   -- set by the release script
local function log(msg) print("[ARF] " .. tostring(msg)) end
local function api() return ArfAPI end

local function getVal(id, fallback)
    if not ARF.options then return fallback end
    local ok, v = pcall(function() local o = ARF.options:getOption(id); if o then return o:getValue() end end)
    if ok and v ~= nil then return v end
    return fallback
end

local function call(name, ...)
    local a = api()
    if not (a and a[name]) then return nil end
    local ok, r = pcall(a[name], ...)
    if ok then return r end
    log(name .. " failed: " .. tostring(r))
    return nil
end

local function split(text, sep)
    local out = {}
    if not text or text == "" then return out end
    for part in (text .. sep):gmatch("(.-)" .. sep) do table.insert(out, part) end
    return out
end

-- ---------------------------------------------------------------- engine settings

-- shared with the settings window (PZ3DRenderFrameworkUI.lua)
ARF.getVal = function(id, fallback) return getVal(id, fallback) end
ARF.call = function(name, ...) return call(name, ...) end
ARF.split = function(text, sep) return split(text, sep) end
ARF.log = log

-- which jar ZombieBuddy actually loaded (shows up in console.txt before anything else can fail)
log("Lua build " .. ARF.LUA_BUILD .. " | jar build " .. tostring(call("build") or (api() and "older than tc83" or "Java side not loaded")))

function ARF.push()
    local a = api()
    if not a then
        log("Java side not loaded - is ZombieBuddy installed and the Cairn jar approved?")
        return false
    end
    call("configure",
        getVal("enabled", true) == true,
        getVal("pbr", true) == true,
        tonumber(getVal("specular", 0.35)) or 0.35,
        getVal("wet", true) == true,
        getVal("hdr", true) == true,
        getVal("post", true) == true,
        getVal("hotReload", true) == true)
    call("setFov", tonumber(getVal("fov", 78)) or 78)
    call("setLoading", false, false)
    call("setEffects", getVal("reflections", false) == true, getVal("volumetricLight", false) == true)
    call("setPad", getVal("padEnabled", true) == true, tonumber(getVal("padLook", 180)) or 180,
        tonumber(getVal("padCurve", 2)) or 2, getVal("padInvertY", false) == true,
        tonumber(getVal("padAds", 0.55)) or 0.55, getVal("padAccel", true) == true)
    call("setSmooth", false, false,
        tonumber(getVal("motionBlur", 0.35)) or 0.35,
        ARF.RENDER_SCALES[tonumber(getVal("renderScale", 1)) or 1] or 1.0,
        tonumber(getVal("sharpen", 0.35)) or 0.35,
        ARF.FPS_TARGETS[tonumber(getVal("targetFps", 1)) or 1] or 0)
    return true
end

function ARF_status()
    local text = call("describe") or "Java side not loaded"
    log(text)
    return text
end

function ARF_reload()
    call("reload")
    log("reloading the shader pack")
end

function ARF_installExample()
    local r = call("installExamples") or "Java side not loaded"
    log(r)
    return r
end

ARF.RENDER_SCALES = { 1.0, 0.9, 0.85, 0.77, 0.67, 0.59, 0.5 }
-- no "%" in labels: ModOptions runs combo labels through getText/String.format, which throws on "%"
ARF.RENDER_SCALE_NAMES = { "100 percent (native)", "90 percent", "85 percent", "77 percent (quality)", "67 percent (balanced)", "59 percent (performance)", "50 percent" }
ARF.FPS_TARGETS = { 0, 30, 45, 60, 75, 90, 120, 144 }
ARF.FPS_TARGET_NAMES = { "Off", "30 FPS", "45 FPS", "60 FPS", "75 FPS", "90 FPS", "120 FPS", "144 FPS" }

local function buildOptions()
    if not (PZAPI and PZAPI.ModOptions) then
        log("PZAPI.ModOptions not found - Build 42 required for the options menu.")
        return
    end
    local o = PZAPI.ModOptions:create(ARF.MOD_ID, "Cairn - Render Framework (ARF)")
    o:addTitle("Atomics Render Framework 1.3 by AtomicHD")
    o:addDescription("ARF is the render engine of the 3D view: PBR lighting, HDR with bloom and tonemapping, and ARF shader packs. Pick and tune shader packs (ARF and Minecraft) in the ARF panel: the Shaders button at the top of the screen, or F10.")
    o:addTickBox("enabled", "Use ARF", true, "Off = Cairn's own lighting, no ARF post-processing.")
    o:addSlider("fov", "Field of view (degrees)", 60, 110, 1, 78, "Overview 3D and photo mode. The 3D iso view keeps its fixed angle.")
    o:addSeparator()
    o:addTickBox("pbr", "PBR lighting", true, "GGX specular highlights and metal/rough materials on the world. Applies immediately.")
    o:addSlider("specular", "Specular strength", 0, 2, 0.05, 0.35, "How strong highlights and reflections are.")
    o:addTickBox("wet", "Wet surfaces in rain", true, "Outdoor ground darkens and turns glossy while it rains, then dries.")
    o:addTickBox("reflections", "Screen-space reflections (heavy)", false, "Wet streets and puddles reflect the world. The most expensive ARF effect: off by default. Off = much faster.")
    o:addTickBox("volumetricLight", "Volumetric light (heavy)", false, "Sun shafts, haze and glow around lamps. Expensive: off by default. Off = faster.")
    o:addSeparator()
    o:addTickBox("hdr", "HDR scene buffer", true, "Keeps highlights brighter than white for bloom and tonemapping.")
    o:addTickBox("post", "Post-processing when no pack is selected", true, "ARF's default look: bloom, tonemap, FXAA. Packs always run.")
    o:addTickBox("hotReload", "Reload packs when their files change", true, "For pack authors: edit, save, see it in game.")
    o:addTickBox("showButton", "Show the Shaders button", false, "A small button at the top of the screen that opens the ARF panel.")
    o:addSeparator()
    o:addTitle("Smoothness and performance")
    o:addSlider("motionBlur", "Camera motion blur", 0, 1, 0.05, 0.35, "Blur when the camera turns or moves fast, like a film camera. Makes 30-60 FPS feel smoother. Your own arms and weapon stay sharp. 0 = off.")
    local rs = o:addComboBox("renderScale", "3D render scale", "Draws the 3D world at a lower resolution and upscales it with sharpening. Big FPS gain when the graphics card is the limit. The HUD stays at full resolution.")
    for i, label in ipairs(ARF.RENDER_SCALE_NAMES) do rs:addItem(label, i == 1) end
    o:addSlider("sharpen", "Sharpening", 0, 1, 0.05, 0.35, "Sharpens the upscaled image and TAA.")
    local fps = o:addComboBox("targetFps", "Auto quality: FPS target", "ARF measures its own GPU time and lowers reflection and volumetric quality to hold this frame rate, raising it again when there is room. Off = always full quality.")
    for i, label in ipairs(ARF.FPS_TARGET_NAMES) do fps:addItem(label, i == 1) end
    o:addSeparator()
    o:addTitle("Controllers")
    o:addDescription("A controller plays in Cairn's 3D iso view with the game's own controls. A second controller joins as player 2 in split screen (press A on it in game), with its own 3D iso view. Settings: Options > Mods > Cairn360.")
    o:addSeparator()
    o:addTickBox("showPerf", "Show FPS and ARF GPU time in the ARF panel", true, "")
    o:addSeparator()
    local ok = pcall(function()
        o:addKeyBind("panelKey", "Open the ARF shader pack panel", 0)
    end)
    if not ok then log("this ModOptions has no key binds - use ARF_panel() in the console") end
    o.apply = function(self)
        ARF.push()
        if ARF.button then ARF.button:setVisible(getVal("showButton", false) == true) end
    end
    ARF.options = o
end

buildOptions()

if PZAPI and PZAPI.ModOptions and PZAPI.ModOptions.load then
    local nativeLoad = PZAPI.ModOptions.load
    function PZAPI.ModOptions:load(...)
        local r = nativeLoad(self, ...)
        pcall(ARF.push)
        return r
    end
end

Events.OnGameBoot.Add(function()
    ARF.push()
    local r = call("firstRun")
    if r then log(r) end
end)
Events.OnGameStart.Add(function()
    ARF.push()
    if call("startIn3D") == true then log("entering the 3D view built on the loading screen") end
    local st = call("loadingStatus")
    if st then log("loading-screen 3D preload: " .. tostring(st)) end
end)

-- ---------------------------------------------------------------- world and player state for packs

local function num(f, default)
    local ok, v = pcall(f)
    if ok and type(v) == "number" then return v end
    return default
end

local function bool(f, default)
    local ok, v = pcall(f)
    if ok and v ~= nil then return v and true or false end
    return default
end

local function clamp01(v) if v < 0 then return 0 elseif v > 1 then return 1 end return v end

-- a stat on its known scale (1 or 100); a 0..1 stat that reads above 1 is taken as 0..100
local function scaled(v, scale)
    if type(v) ~= "number" then return 0 end
    if scale == 1 and v > 1.0 then return v / 100 end
    return v / scale
end

local function bdOf(player)
    local ok, bd = pcall(function() return player:getBodyDamage() end)
    return ok and bd or nil
end

local function stat(stats, upper, getter)
    -- Build 42 moved stats to CharacterStat; older builds had getters
    local v = num(function() return stats:get(CharacterStat[upper]) end, nil)
    if v == nil then v = num(function() return stats[getter](stats) end, 0) end
    return v
end

local lastPush = 0
Events.OnTick.Add(function()
    local a = api()
    if not a then return end
    local now = getTimestampMs()
    if now - lastPush < 1000 then return end
    lastPush = now
    local player = getPlayer and getPlayer()
    local cm = getClimateManager and getClimateManager()
    local gt = getGameTime and getGameTime()
    local rain = cm and num(function() return cm:getRainIntensity() end, 0) or 0
    local snow = cm and num(function() return cm:getSnowIntensity() end, 0) or 0
    local fog = cm and num(function() return cm:getFogIntensity() end, 0) or 0
    local wind = cm and num(function() return cm:getWindIntensity() end, 0) or 0
    local clouds = cm and num(function() return cm:getCloudIntensity() end, 0) or 0
    local outdoors = true
    if player then
        local square = player:getCurrentSquare()
        if square then outdoors = square:isOutside() end
    end
    local nightVision = false
    if player then
        nightVision = bool(function() return player:hasTrait(CharacterTrait.NIGHT_VISION) end, nil)
        if nightVision == nil then nightVision = bool(function() return player:HasTrait("NightVision") end, false) end
    end
    local day = gt and num(function() return math.floor(gt:getWorldAgeHours() / 24) end, 0) or 0
    local month = gt and num(function() return gt:getMonth() end, 0) or 0   -- 0 = January
    local season = (month >= 2 and month <= 4) and 0 or ((month >= 5 and month <= 7) and 1 or ((month >= 8 and month <= 10) and 2 or 3))
    call("setWorld", rain, snow, fog, wind, clouds, outdoors, nightVision, day, season)
    if player then
        local stats = player:getStats()
        local health = num(function() return player:getBodyDamage():getOverallBodyHealth() / 100 end, 1)
        local panic = stats and stat(stats, "PANIC", "getPanic") / 100 or 0
        local drunk = stats and stat(stats, "INTOXICATION", "getDrunkenness") / 100 or 0
        local aiming = bool(function() return player:isAiming() end, false)
        local inVehicle = bool(function() return player:getVehicle() ~= nil end, false)
        call("setPlayer", health, panic, drunk, aiming, inVehicle)
        -- the body (ARF API 3)
        local tired = clamp01(scaled(stat(stats, "FATIGUE", "getFatigue"), 1))
        local sick = clamp01(math.max(scaled(stat(stats, "SICKNESS", "getSickness"), 1),
            scaled(stat(stats, "FOOD_SICKNESS", "getFoodSickness"), 100), scaled(stat(stats, "ZOMBIE_FEVER", "getFever"), 100) * 0.8))
        local bd = bdOf(player)
        local temp = num(function() return stats:get(CharacterStat.TEMPERATURE) end, nil)
        if temp == nil then temp = num(function() return bd:getTemperature() end, 37) end
        local cold = clamp01((36.6 - temp) / 2.6)
        local wetRaw = num(function() return stats:get(CharacterStat.WETNESS) end, nil)
        if wetRaw == nil then wetRaw = num(function() return bd:getWetness() end, 0) end
        local wet = clamp01(scaled(wetRaw, 100))
        local pain = clamp01(scaled(stat(stats, "PAIN", "getPain"), 100))
        local endurance = num(function() return stats:get(CharacterStat.ENDURANCE) end, nil)
        if endurance == nil then endurance = num(function() return stats:getEndurance() end, 1) end
        endurance = clamp01(scaled(endurance, 1))
        local airTemp = cm and num(function() return cm:getTemperature() end, 15) or 15
        call("setBody", tired, sick, cold, wet, pain, 1 - endurance, airTemp)
    end
end)

-- the hit flash: watch health every tick
local lastHealth
local healthTick = 0
Events.OnTick.Add(function()
    healthTick = healthTick + 1
    if healthTick % 6 ~= 0 then return end      -- 10 times a second is plenty to notice a hit
    local player = getPlayer and getPlayer()
    if not player then lastHealth = nil; return end
    local h = num(function() return player:getBodyDamage():getOverallBodyHealth() end, nil)
    if h == nil then return end
    if lastHealth and h < lastHealth - 0.4 and api() then call("hit", (lastHealth - h) / 100) end
    lastHealth = h
end)

-- ---------------------------------------------------------------- controller

local function easeOut(t) t = math.max(0, math.min(1, t)); return 1 - (1 - t) * (1 - t) * (1 - t) end

-- tell Java when a controller UI (inventory, radial menu, our panels) has the pad, so 3D look and triggers pause
local padUiWas = nil
local padTick = 0
Events.OnTick.Add(function()
    padTick = padTick + 1
    if padTick % 5 ~= 0 then return end
    local focused = false
    pcall(function()
        local player = getPlayer()
        if player and player:getJoypadBind() ~= -1 then
            local jd = JoypadState.players[player:getPlayerNum() + 1]
            focused = jd ~= nil and jd.focus ~= nil
        end
    end)
    if focused ~= padUiWas and api() then
        padUiWas = focused
        call("padUi", focused)
    end
end)

ArfPadMenu = ISCollapsableWindow:derive("ArfPadMenu")
ArfPadMenu.instance = nil
local PAD_ITEMS = {
    { "Next 3D view (F7)", function() if CairnAPI then CairnAPI.cycle() end end },
    { "Isometric 3D  <->  Overview 3D", function() if CairnAPI then CairnAPI.togglePerspective() end end },
    { "Shader packs (ARF panel)", function() ARF_panel() end, true },
    { "Close", function() end },
}

function ArfPadMenu:new(x, y)
    local o = ISCollapsableWindow:new(x, y, 320, 64 + #PAD_ITEMS * 26)
    setmetatable(o, self)
    self.__index = self
    o.title = "Cairn - controller"
    o.resizable = false
    o.sel = 1
    o.openAt = getTimestampMs()
    return o
end

function ArfPadMenu:createChildren()
    ISCollapsableWindow.createChildren(self)
    self.buttons = {}
    local y = self:titleBarHeight() + 30
    for i, item in ipairs(PAD_ITEMS) do
        local b = ISButton:new(10, y, self.width - 20, 22, item[1], self, ArfPadMenu.onItem)
        b.arg = i
        b:initialise()
        b:instantiate()
        self:addChild(b)
        self.buttons[i] = b
        y = y + 26
    end
end

function ArfPadMenu:prerender()
    local k = easeOut((getTimestampMs() - (self.openAt or 0)) / 160)
    if self.backgroundColor then self.backgroundColor.a = 0.85 * k end
    ISCollapsableWindow.prerender(self)
    local st = call("padStatus")
    self:drawText(type(st) == "string" and st:sub(1, 46) or "", 10, self:titleBarHeight() + 8, 0.6, 0.85, 1, k, FONT)
    for i, b in ipairs(self.buttons or {}) do
        b.borderColor = i == self.sel and { r = 1, g = 0.85, b = 0.4, a = 1 } or { r = 0.4, g = 0.4, b = 0.4, a = 1 }
    end
end

function ArfPadMenu:onItem(button) self:activate(button.arg) end
function ArfPadMenu:activate(i)
    local item = PAD_ITEMS[i]
    self:close()
    if item then pcall(item[2]) end
end
function ArfPadMenu:onJoypadDirUp() self.sel = self.sel > 1 and self.sel - 1 or #PAD_ITEMS end
function ArfPadMenu:onJoypadDirDown() self.sel = self.sel < #PAD_ITEMS and self.sel + 1 or 1 end
function ArfPadMenu:onJoypadDown(button)
    if not Joypad then return end
    if button == Joypad.AButton then self:activate(self.sel)
    elseif button == Joypad.BButton then self:close() end
end
function ArfPadMenu:close()
    ISCollapsableWindow.close(self)
    self:removeFromUIManager()
    if self.joypadPlayer then pcall(function() setJoypadFocus(self.joypadPlayer, nil) end) end
    ArfPadMenu.instance = nil
end

function ARF_padMenu()
    if ArfPadMenu.instance then ArfPadMenu.instance:close(); return end
    local w = ArfPadMenu:new(getCore():getScreenWidth() / 2 - 160, 120)
    w:initialise()
    w:addToUIManager()
    ArfPadMenu.instance = w
    pcall(function()
        local player = getPlayer()
        if player and player:getJoypadBind() ~= -1 then
            w.joypadPlayer = player:getPlayerNum()
            setJoypadFocus(w.joypadPlayer, w)
        end
    end)
end

if LuaEventManager and LuaEventManager.AddEvent then
    pcall(function() LuaEventManager.AddEvent("OnARFPadMenu") end)
end
pcall(function() Events.OnARFPadMenu.Add(function() ARF_padMenu() end) end)

-- ---------------------------------------------------------------- the ARF pack panel

ArfPackPanel = ISCollapsableWindow:derive("ArfPackPanel")
ArfPackPanel.instance = nil
local ROW = 22
local FONT = UIFont.Small

function ArfPackPanel:new(x, y)
    local o = ISCollapsableWindow:new(x, y, 460, 540)
    setmetatable(o, self)
    self.__index = self
    o.title = "ARF shader pack"
    o.resizable = false
    o.page = 0
    o.rows = {}
    o.lastStatus = 0
    o.openAt = getTimestampMs()
    o.homeY = y
    o.fade = 0
    o.sel = 1             -- controller selection (index into the option lines)
    o.perfText = ""
    o.perfAt = 0
    return o
end

function ArfPackPanel:button(x, y, w, title, fn, arg)
    local b = ISButton:new(x, y, w, ROW - 2, title, self, fn)
    b.arg = arg
    b:initialise()
    b:instantiate()
    self:addChild(b)
    return b
end

function ArfPackPanel:createChildren()
    ISCollapsableWindow.createChildren(self)
    local top = self:titleBarHeight() + 8
    self:button(10, top, 26, "<", ArfPackPanel.onPack, -1)
    self:button(self.width - 36, top, 26, ">", ArfPackPanel.onPack, 1)
    self.profileY = top + 64
    self.optionsY = top + 64 + ROW + 8
    local bottom = self.height - 30
    self:button(10, bottom, 90, "Reload", ArfPackPanel.onReload)
    self:button(105, bottom, 90, "Reset", ArfPackPanel.onReset)
    self:button(200, bottom, 70, "< Page", ArfPackPanel.onPage, -1)
    self:button(275, bottom, 70, "Page >", ArfPackPanel.onPage, 1)
    self:button(350, bottom, 100, "Install packs", ArfPackPanel.onExample)
    self:refresh()
end

function ArfPackPanel:clearRows()
    for _, c in ipairs(self.rows) do self:removeChild(c) end
    self.rows = {}
end

-- every pack in Zomboid/shaderpacks: { "", name1, name2, ... } ("" = no pack, ARF's default look)
local function packList()
    local list, kinds = { "" }, { [""] = "" }
    for _, line in ipairs(split(call("allPacks") or "", "\n")) do
        local name, kind = line:match("^(.*)|(%a+)$")
        if name and kind ~= "bad" then table.insert(list, name); kinds[name] = kind end
    end
    return list, kinds
end

function ArfPackPanel:refresh()
    self:clearRows()
    local list, kinds = packList()
    local current = call("selectedAny") or ""
    self.packIndex, self.packCount = 1, #list
    for i, p in ipairs(list) do if p == current then self.packIndex = i end end
    self.iris = (kinds[current] == "iris" or call("kind", current) == "iris") and current or nil
    self.visible = {}
    self.pages = 1
    if self.iris then return end   -- Minecraft packs: options live in <pack>.txt
    self.info = split(call("packInfo") or "||||", "|")
    -- profiles
    local x = 10
    for _, name in ipairs(split(call("profiles") or "", "\n")) do
        local w = getTextManager():MeasureStringX(FONT, name) + 16
        local b = self:button(x, self.profileY, w, name, ArfPackPanel.onProfile, name)
        if name == (call("profile") or "") then b.backgroundColor = { r = 0.25, g = 0.45, b = 0.25, a = 1 } end
        table.insert(self.rows, b)
        x = x + w + 4
    end
    -- options, one page at a time
    self.lines = split(call("options") or "", "\n")
    local perPage = math.floor((self.height - 40 - self.optionsY) / ROW)
    self.pages = math.max(1, math.ceil(#self.lines / perPage))
    self.page = math.max(0, math.min(self.page, self.pages - 1))
    self.visible = {}
    local y = self.optionsY
    for i = self.page * perPage + 1, math.min(#self.lines, (self.page + 1) * perPage) do
        local line = self.lines[i]
        if line ~= "" then
            local f = split(line, "|")
            local row = { y = y, separator = (line == "-"), id = f[1], kind = f[2], value = f[3], label = f[4], tooltip = f[5], index = i }
            if not row.separator then
                if row.kind == "bool" then
                    table.insert(self.rows, self:button(self.width - 90, y, 80, row.value == "true" and "ON" or "OFF", ArfPackPanel.onStep, row.id))
                else
                    table.insert(self.rows, self:button(self.width - 120, y, 26, "-", ArfPackPanel.onStepDown, row.id))
                    table.insert(self.rows, self:button(self.width - 36, y, 26, "+", ArfPackPanel.onStep, row.id))
                end
            end
            table.insert(self.visible, row)
            y = y + (row.separator and ROW / 2 or ROW)
        end
    end
end

local function easeOut(t) t = math.max(0, math.min(1, t)); return 1 - (1 - t) * (1 - t) * (1 - t) end

-- slide/fade in over 180 ms, out over 140 ms
function ArfPackPanel:animate()
    local now = getTimestampMs()
    local k
    if self.closingAt then
        k = 1 - easeOut((now - self.closingAt) / 140)
        if k <= 0 then self:close(); return false end
    else
        k = easeOut((now - (self.openAt or now)) / 180)
    end
    if k < 1 or self.closingAt then
        if not self.dragging then self:setY(self.homeY + (1 - k) * 28) end
    elseif not self.settled then
        self.settled = true
    end
    if self.settled and not self.closingAt then self.homeY = self:getY() end
    self.fade = k
    if self.backgroundColor then self.backgroundColor.a = 0.8 * k end
    if self.borderColor then self.borderColor.a = 0.5 * k end
    return true
end

function ArfPackPanel:animatedClose()
    if self.closingAt then return end
    self.homeY = self:getY()
    self.closingAt = getTimestampMs()
end

function ArfPackPanel:prerender()
    if not self:animate() then return end
    ISCollapsableWindow.prerender(self)
    local now = getTimestampMs()
    -- hover / controller selection, eased
    local my = self:getMouseY()
    for i, row in ipairs(self.visible or {}) do
        if not row.separator then
            local hot = (my >= row.y and my < row.y + ROW) or row.index == self.sel
            row.glow = (row.glow or 0) + ((hot and 1 or 0) - (row.glow or 0)) * 0.25
            if row.glow > 0.02 then self:drawRect(6, row.y, self.width - 12, ROW - 2, 0.12 * row.glow * self.fade, 1, 1, 1) end
            if self.flashId == row.id and now - (self.flashAt or 0) < 450 then
                local a = 1 - (now - self.flashAt) / 450
                self:drawRect(6, row.y, self.width - 12, ROW - 2, 0.25 * a * self.fade, 1, 0.85, 0.4)
            end
        end
    end
    -- performance line, refreshed twice a second
    if getVal("showPerf", true) == true then
        if now - (self.perfAt or 0) > 500 then self.perfAt = now; local t = call("timing"); self.perfText = type(t) == "string" and t or "" end
        if self.perfText ~= "" then
            self:drawText(self.perfText:sub(1, 78), 10, self.height - 80, 0.55, 0.8, 0.55, self.fade, FONT)
        end
    end
    local top = self:titleBarHeight() + 8
    local counter = "[" .. (self.packIndex or 1) .. "/" .. (self.packCount or 1) .. "] "
    if self.iris then
        self:drawTextCentre(self.iris, self.width / 2, top + 2, 1, 1, 1, 1, UIFont.Medium)
        self:drawTextCentre("Minecraft shader pack (Iris / OptiFine)", self.width / 2, top + 22, 0.7, 0.7, 0.7, 1, FONT)
        local status = call("irisStatus") or "not loaded"
        self:drawText((counter .. status):sub(1, 70), 10, top + 42, 0.6, 0.85, 1, 1, FONT)
        self:drawText("This pack's options go in a text file next to it:", 12, self.profileY + 4, 1, 1, 1, 1, FONT)
        self:drawText("Zomboid/shaderpacks/" .. self.iris .. ".txt", 12, self.profileY + 24, 1, 0.9, 0.5, 1, FONT)
        self:drawText("with lines like  profile=MEDIUM  then press Reload.", 12, self.profileY + 44, 1, 1, 1, 1, FONT)
        self:drawText("Use < > to pick another pack.", 12, self.profileY + 76, 0.7, 0.7, 0.7, 1, FONT)
        return
    end
    local info = self.info or {}
    local title = info[1] ~= "" and info[1] or "ARF default"
    if info[5] == "builtin" and (call("selectedAny") or "") == "" then title = "No pack - ARF default look" end
    if info[2] and info[2] ~= "" then title = title .. "  v" .. info[2] end
    self:drawTextCentre(title, self.width / 2, top + 2, 1, 1, 1, 1, UIFont.Medium)
    if info[3] and info[3] ~= "" then self:drawTextCentre("by " .. info[3], self.width / 2, top + 22, 0.7, 0.7, 0.7, 1, FONT) end
    local status = call("status") or "ARF Java side not loaded"
    self:drawText((counter .. status):sub(1, 70), 10, top + 42, 0.6, 0.85, 1, 1, FONT)
    for _, row in ipairs(self.visible or {}) do
        if row.separator then
            self:drawRect(10, row.y + ROW / 4, self.width - 20, 1, 0.3, 1, 1, 1)
        else
            self:drawText(row.label or row.id, 12, row.y + 2, 1, 1, 1, 1, FONT)
            if row.kind ~= "bool" then
                self:drawTextCentre(row.value or "", self.width - 64, row.y + 2, 1, 0.9, 0.5, 1, FONT)
            end
        end
    end
    if (self.pages or 1) > 1 then
        self:drawText("page " .. (self.page + 1) .. "/" .. self.pages, 10, self.height - 46, 0.6, 0.6, 0.6, 1, FONT)
    end
end

function ArfPackPanel:onMouseMove(dx, dy)
    ISCollapsableWindow.onMouseMove(self, dx, dy)
    local my = self:getMouseY()
    self.tooltipText = nil
    for _, row in ipairs(self.visible or {}) do
        if not row.separator and my >= row.y and my < row.y + ROW and row.tooltip and row.tooltip ~= "" then
            self.tooltipText = row.tooltip
        end
    end
end

function ArfPackPanel:render()
    ISCollapsableWindow.render(self)
    if self.tooltipText then
        self:drawText(self.tooltipText:sub(1, 80), 10, self.height - 62, 0.8, 0.8, 0.6, 1, FONT)
    end
end

function ArfPackPanel:flash(id) self.flashId = id; self.flashAt = getTimestampMs() end
function ArfPackPanel:onStep(button) call("stepOption", button.arg, 1); self:flash(button.arg); self:refresh() end
function ArfPackPanel:onStepDown(button) call("stepOption", button.arg, -1); self:flash(button.arg); self:refresh() end
function ArfPackPanel:onProfile(button) call("setProfile", button.arg); self:refresh() end
function ArfPackPanel:onReload() call("reload"); self:refresh() end
function ArfPackPanel:onReset() if not self.iris then call("resetOptions") end; self:refresh() end
function ArfPackPanel:onPage(button) self.page = self.page + button.arg; self:refresh() end
function ArfPackPanel:onExample()
    local r = ARF_installExample()
    local player = getPlayer and getPlayer()
    if player then pcall(function() player:setHaloNote(r, 120, 200, 255, 300) end) end
    self:refresh()
end

function ArfPackPanel:onPack(button)
    local list = packList()
    local current = call("selectedAny") or ""
    local index = 1
    for i, p in ipairs(list) do if p == current then index = i end end
    index = ((index - 1 + button.arg) % #list) + 1
    call("select", list[index])
    self.page = 0
    self:refresh()
end

function ArfPackPanel:close()
    ISCollapsableWindow.close(self)
    self:removeFromUIManager()
    if self.joypadPlayer then pcall(function() setJoypadFocus(self.joypadPlayer, nil) end) end
    ArfPackPanel.instance = nil
end

-- ---- controller: D-pad / left stick pick a row, left/right change it, A toggles, LB/RB change pack,
-- ---- Y next profile, X reload, B closes
function ArfPackPanel:selectable(i) local l = self.lines and self.lines[i]; return l and l ~= "" and l ~= "-" end
function ArfPackPanel:moveSel(dir)
    if not self.lines or #self.lines == 0 then return end
    local i = self.sel or 1
    for _ = 1, #self.lines do
        i = i + dir
        if i < 1 then i = #self.lines elseif i > #self.lines then i = 1 end
        if self:selectable(i) then break end
    end
    self.sel = i
    local perPage = math.floor((self.height - 40 - self.optionsY) / ROW)
    local page = math.floor((i - 1) / perPage)
    if page ~= self.page then self.page = page; self:refresh() end
end
function ArfPackPanel:selectedId()
    local l = self.lines and self.lines[self.sel or 1]
    if not l or l == "" or l == "-" then return nil end
    return split(l, "|")[1]
end
function ArfPackPanel:stepSel(dir)
    local id = self:selectedId()
    if id then call("stepOption", id, dir); self:flash(id); self:refresh() end
end
function ArfPackPanel:onJoypadDirUp() self:moveSel(-1) end
function ArfPackPanel:onJoypadDirDown() self:moveSel(1) end
function ArfPackPanel:onJoypadDirLeft() self:stepSel(-1) end
function ArfPackPanel:onJoypadDirRight() self:stepSel(1) end
function ArfPackPanel:onJoypadDown(button)
    if not Joypad then return end
    if button == Joypad.AButton then self:stepSel(1)
    elseif button == Joypad.BButton then self:animatedClose()
    elseif button == Joypad.LBumper then self:onPack({ arg = -1 })
    elseif button == Joypad.RBumper then self:onPack({ arg = 1 })
    elseif button == Joypad.XButton then self:onReload()
    elseif button == Joypad.YButton then
        local names = split(call("profiles") or "", "\n")
        if #names > 0 then
            local cur, k = call("profile") or "", 1
            for i, n in ipairs(names) do if n == cur then k = i end end
            call("setProfile", names[(k % #names) + 1]); self:refresh()
        end
    end
end

local function joypadPlayer()
    local ok, p = pcall(function()
        local player = getPlayer()
        if player and player:getJoypadBind() ~= -1 then return player:getPlayerNum() end
        return nil
    end)
    return ok and p or nil
end

function ARF_panel()
    if ArfPackPanel.instance then
        ArfPackPanel.instance:animatedClose()
        return
    end
    if not api() then log("Java side not loaded"); return end
    local w = ArfPackPanel:new(80, 80)
    w:initialise()
    w:addToUIManager()
    ArfPackPanel.instance = w
    w:moveSel(1); w:moveSel(-1)
    local jp = joypadPlayer()
    if jp then
        w.joypadPlayer = jp
        pcall(function() setJoypadFocus(jp, w) end)
    end
end

Events.OnKeyPressed.Add(function(key)
    local want = getVal("panelKey", nil)
    if want and key == want then ARF_panel() end
end)


-- ---------------------------------------------------------------- the Shaders button (opens the ARF panel)

ArfShadersButton = ISUIElement:derive("ArfShadersButton")

function ArfShadersButton:new()
    local w, h = 110, 24
    local o = ISUIElement.new(self, (getCore():getScreenWidth() - w) / 2, 4, w, h)
    return o
end

function ArfShadersButton:render()
    local on = (call("selectedAny") or "") ~= ""
    local hover = self:isMouseOver()
    self:drawRect(0, 0, self.width, self.height, hover and 0.85 or 0.6, 0.06, 0.06, 0.07)
    self:drawRectBorder(0, 0, self.width, self.height, 1, 0.95, 0.8, 0.45)
    local label = on and "Shaders: on" or "Shaders"
    local r, g, b = 1, 0.9, 0.55
    if not on then r, g, b = 0.9, 0.9, 0.9 end
    self:drawTextCentre(label, self.width / 2, (self.height - getTextManager():getFontHeight(FONT)) / 2, r, g, b, 1, FONT)
end

function ArfShadersButton:onMouseDown(x, y)
    ARF_panel()
    return true
end

Events.OnGameStart.Add(function()
    if ARF.button then return end
    ARF.button = ArfShadersButton:new()
    ARF.button:initialise()
    ARF.button:addToUIManager()
    ARF.button:setVisible(getVal("showButton", false) == true)
end)

Events.OnMainMenuEnter.Add(function()
    if ARF.button then ARF.button:removeFromUIManager(); ARF.button = nil end
    if ArfPackPanel.instance then ArfPackPanel.instance:close() end
end)
