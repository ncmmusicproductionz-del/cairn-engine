-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn360 - options page (Options > Mods > Cairn360) and the 3D on/off key.

    Cairn is an isometric 3D engine: Isometric 3D and Overview 3D.
    Keys (Cairn's own): F7 = Isometric 3D on / off (experimental views join the cycle),
          F8 = next ARF shader pack (off by default).
    Hold F7 = the Cairn menu.
    Split screen: a free controller joins as player 2 (A in game) with its own 3D iso view.
    Console: Cairn_status(), Cairn_view("iso" | "overview" | "third" | "off")
]]
require "PZAPI/ModOptions"

CairnOptions = CairnOptions or {}
local O = CairnOptions
O.MOD_ID = "Cairn3D"

local function log(msg) print("[Cairn] " .. tostring(msg)) end
local function api() return CairnAPI end

local SKIES = { "auto", "off" }
local SKY_LABELS = { auto = "Automatic (weather and time of day)", off = "Off (plain sky colour)" }
local QUALITY = { "low", "medium", "high", "ultra" }
local QUALITY_LABELS = { "Low (weaker PCs)", "Medium", "High", "Ultra" }
local FOOTAGE = { "", "light", "heavy" }
-- texture packs found at boot: { id = folder name, key = option id }
O.PACKS = O.PACKS or {}
local FOOTAGE_LABELS = { "Off", "Light", "Heavy" }

local function getVal(id, fallback)
    if not O.options then return fallback end
    local ok, v = pcall(function() local o = O.options:getOption(id); if o then return o:getValue() end end)
    if ok and v ~= nil then return v end
    return fallback
end

function O.push()
    local a = api()
    if not a then return false end
    a.setSetting("viewRadius", tostring(math.floor(tonumber(getVal("viewRadius", 22)) or 22)))
    a.setSetting("skybox", SKIES[tonumber(getVal("skybox", 1)) or 1] or "auto")
    a.setSetting("footage", FOOTAGE[tonumber(getVal("footage", 1)) or 1] or "")
    a.setFlag("bushes3d", getVal("bushes3d", true) == true)
    a.setFlag("grass3d", getVal("grass3d", true) == true)
    a.setFlag("cardsIso", getVal("cardsIso", true) == true)
    a.setFlag("rugs3d", getVal("rugs3d", true) == true)
    a.setFlag("middlenames", getVal("middlenames", false) == true)
    a.setSetting("modelHeight", tostring(tonumber(getVal("modelHeight", 0)) or 0))
    a.setSetting("mouseSensitivity", tostring(tonumber(getVal("mouseSensitivity", 1)) or 1))
    a.setFlag("invertMouse", getVal("invertMouse", false) == true)
    a.setFlag("crosshair", getVal("crosshair", true) == true)
    a.setFlag("arfIso", getVal("arfIso", true) == true)
    a.setFlag("furniture3d", getVal("furniture3d", true) == true)
    a.setFlag("roofs3d", getVal("roofs3d", true) == true)
    a.setFlag("frames3d", getVal("frames3d", true) == true)
    a.setFlag("roofDetail", getVal("roofDetail", false) == true)
    a.setFlag("roofRemaster", getVal("roofRemaster", true) == true)
    a.setFlag("roofLight", getVal("roofLight", false) == true)
    a.setFlag("signs3d", getVal("signs3d", true) == true)
    a.setFlag("isoStep45", getVal("isoStep45", false) == true)
    a.setSetting("isoCutaway", getVal("isoCutaway", true) == true and "auto" or "off")
    a.setFlag("fences3d", getVal("fences3d", true) == true)
    a.setFlag("gameModels", getVal("gameModels", true) == true)
    a.setFlag("items3d", getVal("items3d", true) == true)
    a.setFlag("smoothMips", getVal("smoothMips", false) == true)
    a.setSetting("gfxQuality", QUALITY[tonumber(getVal("gfxQuality", 3)) or 3] or "high")
    a.setFlag("shadows", getVal("shadows", true) == true)
    a.setFlag("ambientOcclusion", getVal("ambientOcclusion", true) == true)
    a.setFlag("antiAliasing", getVal("antiAliasing", true) == true)
    a.setFlag("temporalAA", false)   -- temporal smoothing was removed in 1.19 (it softened and smeared moving things)
    a.setFlag("textureFilter", getVal("textureFilter", true) == true)
    a.setFlag("cinematicColor", getVal("cinematicColor", true) == true)
    a.setFlag("nightLights", getVal("nightLights", true) == true)
    a.setFlag("surfaceDetail", getVal("surfaceDetail", true) == true)
    a.setFlag("smoothRebuild", getVal("smoothRebuild", true) == true)
    a.setFlag("compass", getVal("compass", true) == true)
    a.setFlag("weather3d", getVal("weather3d", true) == true)
    a.setSetting("rainParticles", tostring(math.floor(tonumber(getVal("rainParticles", 5000)) or 5000)))
    a.setFlag("lightCones", getVal("lightCones", true) == true)
    a.setFlag("fitBoxes", getVal("fitBoxes", true) == true)
    local on, known = {}, {}
    for _, p in ipairs(O.PACKS) do
        known[p.id] = true
        if getVal(p.key, false) == true then table.insert(on, p.id) end
    end
    -- packs found after the game started (Rescan in the Cairn menu) have no tickbox here: the menu keeps them in packsExtra
    for id in string.gmatch(a.setting("packsExtra") or "", "[^,]+") do
        if not known[id] then table.insert(on, id) end
    end
    a.setSetting("texturePacks", table.concat(on, ","))
    a.setFlag("seasonalPacks", getVal("seasonalPacks", true) == true)
    a.setSetting("compassCorner", (tonumber(getVal("compassCorner", 1)) or 1) == 2 and "left" or "right")
    a.setSetting("compassSize", tostring(tonumber(getVal("compassSize", 1)) or 1))
    a.setFlag("tpsMouse", getVal("tpsMouse", true) == true)
    a.setSetting("tpsFacing", (tonumber(getVal("tpsFacing", 1)) or 1) == 2 and "camera" or "auto")
    a.setSetting("tpsShoulder", (tonumber(getVal("tpsShoulder", 1)) or 1) == 2 and "left" or "right")
    a.setSetting("tpsDistance", tostring(tonumber(getVal("tpsDistance", 1)) or 1))
    return true
end

-- For the Cairn menu (PZ3DRenderFrameworkUI.lua): read and change these options from outside.
O.get = function(id, fallback) return getVal(id, fallback) end
local saveAt = nil
function O.set(id, value)
    if not O.options then return end
    pcall(function() O.options:getOption(id):setValue(value) end)
    pcall(O.push)
    saveAt = getTimestampMs() + 800
end
function O.has(id)
    if not O.options then return false end
    local ok, v = pcall(function() return O.options:getOption(id) end)
    return ok and v ~= nil
end
Events.OnTick.Add(function()
    if saveAt and getTimestampMs() >= saveAt then
        saveAt = nil
        pcall(function() PZAPI.ModOptions:save() end)
    end
end)
O.QUALITY_LABELS = QUALITY_LABELS
O.FOOTAGE_LABELS = FOOTAGE_LABELS
function O.skyLabels()
    local t = {}
    for _, name in ipairs(SKIES) do table.insert(t, SKY_LABELS[name] or (name:gsub("_", " "))) end
    return t
end

-- ------------------------------------------------------------------ performance modes

-- Five modes, weakest first. Each one sets Cairn's own options (the Options > Mods values).
O.TIER_NAMES = { "Potato", "Low", "Balanced", "High", "Ultra" }
O.TIER_DESCS = {
    "Integrated graphics and old laptops: a small 3D world, no shadows, occlusion or foliage cards, light anti-aliasing.",
    "Older graphics cards: no sun shadows or occlusion, most foliage, a medium 3D world.",
    "Most PCs: soft sun shadows and occlusion, every foliage card, surface detail, 4x anti-aliasing.",
    "Good graphics cards: sharper, longer shadows, detailed roofs, a bigger 3D world.",
    "Strong graphics cards: the biggest shadow map, 8x anti-aliasing, full-resolution occlusion, the biggest 3D world.",
}
O.TIERS = {
    { gfxQuality = 1, viewRadius = 14, shadows = false, ambientOcclusion = false, antiAliasing = true, cinematicColor = false,
      nightLights = true, surfaceDetail = false, smoothRebuild = true, grass3d = false, cardsIso = false, bushes3d = false,
      items3d = false, roofDetail = false, roofLight = true, smoothMips = false, frames3d = false, textureFilter = true, rainParticles = 1000 },
    { gfxQuality = 1, viewRadius = 18, shadows = false, ambientOcclusion = false, antiAliasing = true, cinematicColor = true,
      nightLights = true, surfaceDetail = false, smoothRebuild = true, grass3d = false, cardsIso = false, bushes3d = true,
      items3d = true, roofDetail = false, roofLight = true, smoothMips = false, frames3d = true, textureFilter = true, rainParticles = 2000 },
    { gfxQuality = 2, viewRadius = 22, shadows = true, ambientOcclusion = true, antiAliasing = true, cinematicColor = true,
      nightLights = true, surfaceDetail = true, smoothRebuild = true, grass3d = true, cardsIso = true, bushes3d = true,
      items3d = true, roofDetail = false, roofLight = false, smoothMips = false, frames3d = true, textureFilter = true, rainParticles = 4000 },
    { gfxQuality = 3, viewRadius = 28, shadows = true, ambientOcclusion = true, antiAliasing = true, cinematicColor = true,
      nightLights = true, surfaceDetail = true, smoothRebuild = true, grass3d = true, cardsIso = true, bushes3d = true,
      items3d = true, roofDetail = true, roofLight = false, smoothMips = false, frames3d = true, textureFilter = true, rainParticles = 6000 },
    { gfxQuality = 4, viewRadius = 34, shadows = true, ambientOcclusion = true, antiAliasing = true, cinematicColor = true,
      nightLights = true, surfaceDetail = true, smoothRebuild = true, grass3d = true, cardsIso = true, bushes3d = true,
      items3d = true, roofDetail = true, roofLight = false, smoothMips = false, frames3d = true, textureFilter = true, rainParticles = 8000 },
}
-- the ARF shader pack options (only used while a shader pack is on)
O.ARF_TIERS = {
    { renderScale = 5, reflections = false, volumetricLight = false, motionBlur = 0, targetFps = 2 },
    { renderScale = 5, reflections = false, volumetricLight = false, motionBlur = 0.25, targetFps = 2 },
    { renderScale = 3, reflections = false, volumetricLight = true, motionBlur = 0.3, targetFps = 4 },
    { renderScale = 1, reflections = true, volumetricLight = true, motionBlur = 0.35, targetFps = 4 },
    { renderScale = 1, reflections = true, volumetricLight = true, motionBlur = 0.35, targetFps = 4 },
}

-- The recommended mode for a PC score (0..100; see PcTier.java).
function O.modeForScore(score)
    score = tonumber(score) or 0
    if score < 14 then return 1 end
    if score < 30 then return 2 end
    if score < 50 then return 3 end
    if score < 70 then return 4 end
    return 5
end

-- "1|tier|name|score|gpu|vram|threads|ram|reason|gl|heap|vendor" -> table, or nil until the graphics card was read
function O.pcInfo()
    local a = api()
    if not (a and a.pcInfo) then return nil end
    local ok, s = pcall(a.pcInfo)
    if not ok or type(s) ~= "string" or s:sub(1, 2) ~= "1|" then return nil end
    local f = {}
    for part in string.gmatch(s .. "|", "([^|]*)|") do table.insert(f, part) end
    local score = tonumber(f[4]) or 0
    local mode = O.modeForScore(score)
    return { tier = mode, name = O.TIER_NAMES[mode], score = score, gpu = f[5] or "",
             vram = tonumber(f[6]) or -1, threads = tonumber(f[7]) or 0, ram = tonumber(f[8]) or -1, reason = f[9] or "",
             gl = f[10] or "", heap = tonumber(f[11]) or -1, vendor = f[12] or "" }
end

local function note(msg)
    log(msg)
    pcall(function()
        local p = getPlayer()
        if p and p.setHaloNote then p:setHaloNote(msg, 140, 230, 210, 500) end
    end)
end

local watch = nil   -- the frame-rate check after a mode is applied

-- iso extras and the first mode (1..5) that switches each one on
O.ISO_EXTRAS = { bakedAo = 3, curbs = 3, isoShadows = 4 }

-- The 1.45 iso extras for mode t: switched on when this mode can carry them (contact shadows and curbs cost
-- nothing per frame, so from Balanced; sun shadows need a shadow map, so High and Ultra). A switch is only
-- turned back off if Cairn turned it on, never one the player set by hand.
function O.applyIsoExtras(t)
    local a = api()
    if not (a and a.flagOr and a.setFlag) then return end
    for id, from in pairs(O.ISO_EXTRAS) do
        local mine = a.setting("isoAuto_" .. id) == "1"
        if t >= from then
            if a.flagOr(id, false) ~= true then
                a.setFlag(id, true)
                a.setSetting("isoAuto_" .. id, "1")
            end
        elseif mine then
            a.setFlag(id, false)
            a.setSetting("isoAuto_" .. id, "0")
        end
    end
    a.setSetting("isoExtrasDone", "1")
end

-- Applies mode 1..5 (Potato, Low, Balanced, High, Ultra).
function O.applyTier(t, quiet, why)
    t = math.max(1, math.min(#O.TIERS, math.floor(tonumber(t) or 3)))
    local v = O.TIERS[t]
    if O.options then
        for id, val in pairs(v) do pcall(function() O.options:getOption(id):setValue(val) end) end
    end
    local arf = PZ3DRenderFramework
    if arf and arf.options then
        for id, val in pairs(O.ARF_TIERS[t]) do pcall(function() arf.options:getOption(id):setValue(val) end) end
        pcall(arf.push)
    end
    pcall(O.push)
    pcall(function() PZAPI.ModOptions:save() end)
    local a = api()
    if a then
        pcall(O.applyIsoExtras, t)
        a.setSetting("perfMode", tostring(t))
        a.setSetting("pcTierDone", "1")
    end
    if not quiet then note("Cairn: " .. O.TIER_NAMES[t] .. " mode" .. (why and (" - " .. why) or "") .. ". Change it in the Cairn menu (hold F7) or on the main menu.") end
    -- in game, watch the frame rate for a while and step down once if the PC can't keep up
    watch = { tier = t, samples = {}, since = nil }
    return t
end

function O.currentTier()
    local a = api()
    if not a then return nil end
    local t = tonumber(a.setting("perfMode"))
    if t then return t end
    -- profiles saved by Cairn 1.7 (Potato, Normal, Gaming PC)
    local old = tonumber(a.setting("pcTier"))
    if old then return ({ 1, 3, 4 })[old] end
    return nil
end

-- The detected mode (once the graphics card was read); force = even if one was applied before.
function O.applyRecommended(force)
    local info = O.pcInfo()
    local a = api()
    if not info then
        if a and a.probePc then a.probePc() end
        if force then note("Cairn: still checking this PC - try again in a moment.") end
        return false
    end
    O.applyTier(info.tier, false, "recommended for this PC")
    return true
end

-- First run: read the PC and apply its mode once. Then, for a while after any mode is applied,
-- watch the 3D view's frame rate and step down one mode if it can't keep up.
local tierTick = 0
Events.OnTick.Add(function()
    tierTick = tierTick + 1
    if tierTick % 30 ~= 0 then return end
    local a = api()
    if not (a and a.pcInfo) then return end
    if a.setting("pcTierDone") ~= "1" and getPlayer() then
        if O.applyRecommended(false) then return end
    end
    -- players who ran the setup before 1.45: give them the iso extras their mode can carry, once
    if a.setting("pcTierDone") == "1" and a.setting("isoExtrasDone") ~= "1" then
        local t = O.currentTier()
        if t then pcall(O.applyIsoExtras, t) else a.setSetting("isoExtrasDone", "1") end
    end
    if not watch then return end
    local active = a.active and a.active()
    local paused = isGamePaused and isGamePaused()
    if not active or paused or not getPlayer() then watch.since = nil return end
    local now = getTimestampMs()
    watch.since = watch.since or now
    if now - watch.since < 8000 then return end            -- let the world finish building
    local fps = a.fps and a.fps() or 0
    if fps > 0 then table.insert(watch.samples, fps) end
    if #watch.samples < 40 then return end                -- about 20 seconds of 3D
    local sorted = {}
    for _, v in ipairs(watch.samples) do
        local i = #sorted + 1
        while i > 1 and sorted[i - 1] > v do sorted[i] = sorted[i - 1]; i = i - 1 end
        sorted[i] = v
    end
    local median = sorted[math.max(1, math.floor(#sorted / 2))]
    local t = watch.tier
    watch = nil
    if median < 26 and t > 1 then
        O.applyTier(t - 1, false, "the 3D view ran at " .. median .. " FPS, so one step lower")
    else
        log(O.TIER_NAMES[t] .. " mode: the 3D view runs at about " .. median .. " FPS")
    end
end)
Events.OnGameStart.Add(function() local a = api() if a and a.probePc then a.probePc() end end)

-- Is this texture pack on (its tickbox, or packsExtra for packs found after the game started)?
function O.packOn(id)
    for _, p in ipairs(O.PACKS) do
        if p.id == id then return getVal(p.key, false) == true end
    end
    local a = api()
    if not a then return false end
    return ("," .. (a.setting("packsExtra") or "") .. ","):find("," .. id .. ",", 1, true) ~= nil
end
function O.setPack(id, on)
    for _, p in ipairs(O.PACKS) do
        if p.id == id then O.set(p.key, on == true) return end
    end
    local a = api()
    if not a then return end
    local list = {}
    for x in string.gmatch(a.setting("packsExtra") or "", "[^,]+") do if x ~= id then table.insert(list, x) end end
    if on then table.insert(list, id) end
    a.setSetting("packsExtra", table.concat(list, ","))
    pcall(O.push)
end

local function buildOptions()
    if not (PZAPI and PZAPI.ModOptions) then return end
    local a = api()
    if a then
        for name in string.gmatch(a.skyboxes(), "[^,]+") do table.insert(SKIES, name) end
    end
    local o = PZAPI.ModOptions:create(O.MOD_ID, "Cairn360")
    o:addTitle("Cairn360")
    o:addDescription("Cairn is an isometric 3D engine. F7 = Isometric 3D on / off (experimental views join it from the Cairn menu). A second controller joins as player 2 in split screen (press A on it in game), with its own 3D iso view. Hold F7 (or Shift+F7) = the Cairn menu: graphics, texture packs and the sprites without a 3D model. F8 = next ARF shader pack (shader packs start off). F9 = distant LOD world. [ and ] turn the iso view, Backspace resets it. F6 (bindable below) hides sprites that have no 3D model yet.")
    o:addKeyBind("hideUnassignedKey", "Hide sprites without a 3D model (key)", Keyboard.KEY_F6)
    o:addTickBox("startOverview", "Start in Isometric 3D", true, "Every game starts in 3D Iso view. Off: the game's own view until you press F7 (F7: Isometric 3D, off).")
    o:addTickBox("startIn3Dv2", "Start in 3D (old setting, unused)", false, "Off (default): every game starts in the game's own isometric view and Cairn uses no memory for 3D until you press F7 (F7: Isometric 3D, off). On: a save opens straight into the 3D view you used last.")
    o:addTickBox("viewToast", "Show the view's name when it changes", true, "\"3D Iso\", \"Overview\" or \"3D off\" for a moment at the top of the screen when you press F7.")
    o:addTickBox("showFps", "FPS counter", false, "A small frame-rate counter in the top-left corner while the 3D view is on.")
    o:addSlider("viewRadius", "3D world radius (tiles)", 12, 160, 2, 22,
        "Full-detail 3D world around you. Larger looks further but costs FPS when it rebuilds. Past 40 is heavy (a strong PC, or photo mode); past about 70 it needs a bigger loaded area (FarSight, Experimental tab). The distant LOD world starts where it ends.")

    pcall(function()
        o:addButton("pcRecommended", "Use the recommended settings for this PC", "Cairn reads your graphics card, video memory, CPU and RAM, picks a performance mode (Potato, Low, Balanced, High or Ultra) and sets the quality to match. It does this once by itself; this button does it again. The main menu's Cairn panel and the Cairn menu (hold F7) show what it found.",
            function() if O.applyRecommended then O.applyRecommended(true) end end)
    end)

    o:addSeparator()
    o:addTitle("Graphics quality")
    local gq = o:addComboBox("gfxQuality", "Quality preset", "Low: no sun shadows or ambient occlusion, light anti-aliasing (weaker PCs). Medium: soft sun shadows and ambient occlusion. High: sharper, longer shadows and more lamps. Ultra: the biggest shadow map, full-resolution occlusion and 8x anti-aliasing. The switches below turn single effects off on any preset.")
    for i, label in ipairs(QUALITY_LABELS) do gq:addItem(label, i == 3) end
    o:addTickBox("shadows", "Sun shadows", true, "Buildings, trees, fences and furniture cast real shadows that move with the time of day, plus soft shadows under characters, zombies and cars. Costs some FPS; off on the Low preset.")
    o:addTickBox("ambientOcclusion", "Ambient occlusion", true, "Soft darkening where walls meet floors, in corners and under furniture. Not used while an ARF shader pack is on (packs bring their own).")
    o:addTickBox("antiAliasing", "Anti-aliasing", true, "Smooth edges on walls and roofs, and smooth cut-outs on wire fences, power lines, leaves and railings so they stop shimmering.")
    o:addTickBox("textureFilter", "Steady distant textures", true, "Filters the game's tile art when it is small on screen (distant floors, walls and roofs) so it doesn't sparkle. No extra video memory.")
    o:addTickBox("cinematicColor", "Cinematic colour and exposure", true, "Eyes adjust gently between bright outdoors and dim rooms (night stays dark), with a filmic contrast curve, warm light and cool shade, and a light vignette.")
    o:addTickBox("nightLights", "Night lights", true, "Lit street lamps, lamps and ceiling lights cast smooth pools of light, bulbs glow, and lit rooms make their windows glow at night.")
    o:addTickBox("surfaceDetail", "Surface detail", true, "Fine grit and weathering on ground, walls and roofs up close. Medium preset and above.")
    o:addTickBox("smoothRebuild", "Smooth world rebuild", true, "Rebuilds the 3D world around you a little each frame while you walk instead of all at once, removing the walking stutter.")
    o:addTickBox("weather3d", "Rain and snow in 3D", true, "Rain and snow fall in the 3D view (never indoors or under roofs), the ground gets wet with puddles that mirror the sky and lights, and snow settles on roofs. Dries and melts again over time.")
    o:addSlider("rainParticles", "Rain and snow amount (drops)", 0, 8000, 500, 5000, "How many drops or flakes fall at full rain. Fewer = lighter on the graphics card. The performance mode sets it.")
    o:addTickBox("lightCones", "Flashlight and headlight beams", true, "Flashlights, car headlights, tail and brake lights and police light bars light the 3D world in their real shape at night.")
    o:addTickBox("fitBoxes", "Fit plain objects to their picture", true, "Objects with no 3D model of their own get a shape fitted to their sprite (a stool stays small, a post stays thin) instead of a block the size of the whole tile. Same look in the iso view.")

    o:addSeparator()
    o:addTitle("Texture packs")
    o:addDescription("Texture packs change how the 3D world looks: materials, foliage, rugs, skies, ground and the game's own sprite colours. All off by default. Turn on any mix; when two change the same thing, the one higher in this list wins. Your own packs go in Zomboid/cairn/texturepacks (see the README there). New folders show in the Cairn menu (hold F7 > Packs > Rescan folders) at once, and here after a restart.")
    o:addTickBox("seasonalPacks", "Seasons follow the game's calendar", true, "Autumn Knox switches itself on from September to November and Winter Knox from December to February (in-game date): autumn leaves and leaf litter, then snow on the grass, bushes, kerbs and trees. Distant trees change with the seasons too. Packs you tick below win over the season's pack.")
    O.PACKS = {}
    local list = ""
    if a and a.texturePacks then
        local ok, v = pcall(a.texturePacks)
        if ok and v then list = v end
    end
    for line in string.gmatch(list, "[^\n]+") do
        local id, name, desc = string.match(line, "^([^|]*)|([^|]*)|(.*)$")
        if id and id ~= "" then
            local key = "pack_" .. string.gsub(id, "[^%w_]", "_")
            table.insert(O.PACKS, { id = id, key = key })
            o:addTickBox(key, "Texture pack: " .. name, false, desc)
        end
    end

    pcall(function()
        o:addButton("exportSprites", "Export sprites around me", "In game: saves every sprite within 8 tiles of you (floors, walls, furniture, trees) as PNG files in Zomboid/cairn/export, in the exact layout a texture pack's tiles/ folder uses. Edit them and put them in your pack. Console: Cairn_exportNearby(radius) or Cairn_exportSprites(\"name_prefix\").",
            function() Cairn_exportNearby(8) end)
    end)

    o:addSeparator()
    o:addTitle("Compass")
    o:addTickBox("compass", "Show compass", true, "A small compass in the top corner of the 3D view. It turns with the camera ([ and ] in the iso view), so north is always easy to find. N is red; the mark at the top of the ring is the way the screen faces.")
    local cc = o:addComboBox("compassCorner", "Compass corner", "")
    cc:addItem("Top right", true)
    cc:addItem("Top left", false)
    o:addSlider("compassSize", "Compass size", 0.5, 2, 0.1, 1, "")

    o:addSeparator()
    o:addTitle("Mouse look and models")
    o:addSlider("modelHeight", "Game model height adjust", -0.5, 0.5, 0.02, 0, "Raise (+) or lower (-) characters, zombies and cars in the 3D view if they float or sink into the ground.")
    o:addSlider("mouseSensitivity", "Mouse sensitivity", 0.2, 3, 0.05, 1, "")
    o:addTickBox("invertMouse", "Invert mouse up/down", false, "")
    o:addTickBox("crosshair", "Crosshair", true, "A small cross in the middle of the screen while the mouse is captured.")


    o:addSeparator()
    o:addTitle("Controllers and split screen")
    o:addDescription("A controller plays in the 3D iso view with the game's own controls. Plug one in while you play and press A on it: it joins as player 2 in split screen with its own 3D iso view (players 3 and 4 the same). F7 and the mouse stay with player 1. If a controller doesn't join, tick it in Options > Controller.")
    o:addTickBox("padJoinHint", "Show 'press A to join' for a free controller", true, "A short note on screen when a controller is plugged in that isn't playing yet.")
    o:addTickBox("padTurn", "Controllers turn their 3D iso view with the right stick", true, "Flick the right stick left or right (not while aiming, driving or in a menu) to turn by 90 degrees; hold it down for a second to put the view back.")

    o:addSeparator()
    o:addTitle("Sky and screen")
    local sky = o:addComboBox("skybox", "Skybox", "AtomicHD's painted skies behind the 3D world (overview and photo mode).")
    for i, name in ipairs(SKIES) do
        sky:addItem(SKY_LABELS[name] or (name:gsub("_", " ")), i == 1)
    end
    local ff = o:addComboBox("footage", "Found footage filter", "Camcorder look over the whole screen: grain, scanlines, REC and date.")
    for i, label in ipairs(FOOTAGE_LABELS) do ff:addItem(label, i == 1) end

    o:addSeparator()
    o:addTitle("3D world details")
    o:addTickBox("roofDetail", "Detailed roofs", false, "On: cross gables with gable walls, white fascias and soffits, gutters and downpipes. Off: simple roofs like the game's own, hips and valleys in the roof's colour, clean from every angle.")
    o:addTickBox("roofRemaster", "Remastered roofs", true, "On: shingle rows down every slope, raised ridge and hip caps, valley flashing and brick chimneys on bigger houses. Off: smooth roofs.")
    o:addTickBox("roofLight", "Light roofs", false, "On: just the 3D roof surface and gable ends: no shingle rows, caps, chimneys, soffits, trim or gutters. Lightest roofs; overrides Detailed and Remastered.")
    o:addTickBox("frames3d", "3D window and door frames", true, "Painted frames with sills, mullions and heads around every window and door.")
    o:addTickBox("isoCutaway", "Cut away walls in the iso view", true, "Lowers only the walls between you and the camera and, indoors, the walls of the building you are in, on whichever side the camera is turned to. Every other building stays whole. Off = all walls always full height.")
    o:addTickBox("isoStep45", "Turn the iso view in 45 degree steps", false, "[ and ] turn the isometric 3D view (and the overview) around you, 90 degrees a press, or 45 with this ticked. Backspace puts it back to the game's angle.")
    o:addTickBox("signs3d", "3D signs", true, "Shop signs, street signs, billboards and adverts as solid 3D boards carrying the game's own sign art.")
    o:addTickBox("fences3d", "3D chain-link fences", true, "Chain-link fences built from posts, a top rail and see-through wire mesh instead of the flat fence art.")
    o:addTickBox("gameModels", "Game models in 3D", true, "Characters, zombies, animals and cars are the game's own 3D models, drawn in Cairn's view. Off = simple stand-ins.")
    o:addTickBox("items3d", "Items on the ground in 3D", true, "Dropped items near you are drawn with the game's own item models (needs Game models in 3D).")
    o:addTickBox("roofs3d", "Whole 3D roofs", true, "Pitched roofs built over each house's floor plan: cross gables with valleys where wings meet, hips on square parts, fascia boards, soffits, gutters and downpipes. Flat-roofed buildings keep their own roof.")
    o:addTickBox("bushes3d", "3D bushes (AtomicHD foliage)", true, "Bushes and hedges as upright leaf cards; the season picks the colours.")
    o:addTickBox("grass3d", "3D grass (AtomicHD foliage)", true, "Grass tufts as upright cards.")
    o:addTickBox("cardsIso", "3D foliage in the iso view too", true, "Bushes, grass, ferns and ground plants as 3D foliage cards (and their texture-pack looks) in the 3D iso view as well as overview. Off = the game's flat plant pictures in iso.")
    o:addTickBox("rugs3d", "Hi-res rugs", true, "Rugs and carpets drawn with AtomicHD's top-down rug pictures.")
    o:addTickBox("smoothMips", "Smooth distant textures", false, "Off by default. Mipmapped copies of the game's tile art: less sparkling on distant floors and walls, but on some graphics cards trees, kerbs and walls can show scrambled bits of other game art. Uses some video memory (at most 384 MB).")
    o:addTickBox("arfIso", "Shader packs in 3D iso too", true, "Run the ARF shader pack in the 3D iso view as well as overview.")
    o:addTickBox("middlenames", "Middle-click names", false, "Middle-click anything in 3D to see its game (sprite) name. Rebind: Cairn_namesRebind() in the console.")

    pcall(function()
        o:addButton("arfWindow", "Open the Cairn menu", "The Cairn menu (also: hold F7, or Shift+F7): graphics, texture packs, sprites without a 3D model, ARF shader packs, camera and keys.",
            function() if ARF_panel then ARF_panel() end end)
    end)

    o.apply = function(self) O.push() end
    O.options = o
end

buildOptions()

if PZAPI and PZAPI.ModOptions and PZAPI.ModOptions.load then
    local nativeLoad = PZAPI.ModOptions.load
    function PZAPI.ModOptions:load(...)
        local r = nativeLoad(self, ...)
        pcall(O.push)
        return r
    end
end

Events.OnGameBoot.Add(function() O.push() end)
Events.OnGameStart.Add(function() O.push() end)

-- Third person mouse look: free the cursor while a menu needs it (context menu, pause screen, dialogs)
-- no closures here: this runs often and every closure is garbage for the game's Lua collector
local function visible(ui, getter)
    if not ui then return false end
    local ok, v = pcall(ui[getter], ui)
    return ok and v == true
end
local function cursorNeeded()
    if CairnFP and (CairnFP.inventoryOpen or CairnFP.lootOpen or CairnFP.ticketOpen) then return true end
    if ArfSettings and ArfSettings.instance then return true end
    if getPlayerContextMenu then
        local ok, m = pcall(getPlayerContextMenu, 0)
        if ok and visible(m, "getIsVisible") then return true end
    end
    if ISContextMenu and visible(ISContextMenu.instance, "getIsVisible") then return true end
    if MainScreen and visible(MainScreen.instance, "isVisible") then return true end
    if ISCraftingUI and visible(ISCraftingUI.instance, "isVisible") then return true end
    if CairnMenu and visible(CairnMenu.instance, "isVisible") then return true end
    return false
end

-- Hold F7 (or Shift+F7): open or close the Cairn menu
local menuSeen = nil
Events.OnTick.Add(function()
    local a = api()
    if not (a and a.menuRequests) then return end
    local n = a.menuRequests()
    if menuSeen == nil then menuSeen = n return end
    if n ~= menuSeen then
        menuSeen = n
        if ArfSettings and ArfSettings.toggle then
            if ArfSettings.instance and ArfSettings.instance.capture then return end
            ArfSettings.toggle()
        end
    end
end)

local lastFree = nil
Events.OnTick.Add(function()
    local a = api()
    if not a then return end
    local free = cursorNeeded()
    if free ~= lastFree then
        lastFree = free
        a.setCursorFree(free)
    end
end)

-- Texture pack makers: save game sprites as PNGs (whole frames) in Zomboid/cairn/export
function Cairn_exportNearby(radius)
    local a = api()
    if not a then return end
    local n = a.exportNearby(radius or 8)
    log("exporting " .. tostring(n) .. " sprites around you to Zomboid/cairn/export")
    return n
end

function Cairn_exportSprites(prefix)
    local a = api()
    if not a or not prefix then return end
    local n = a.exportSprites(prefix)
    log("exporting " .. tostring(n) .. " sprites starting with " .. tostring(prefix) .. " to Zomboid/cairn/export")
    return n
end

function Cairn_namesRebind()
    if PZ3DNamePicker and PZ3DNamePicker.startRebind then return PZ3DNamePicker.startRebind() end
    return "name picker not loaded"
end
CairnNames_rebind = Cairn_namesRebind

log("Cairn options loaded")

-- The bindable "hide unassigned sprites" key: sprites Cairn has no 3D model for (drawn as boxes
-- painted with the sprite, or flat on walls) are hidden or shown. They are listed, most common
-- first, in Zomboid/cairn/unassigned.txt.
Events.OnKeyPressed.Add(function(key)
    local want = tonumber(getVal("hideUnassignedKey", Keyboard.KEY_F6)) or Keyboard.KEY_F6
    if key ~= want or want == 0 then return end
    local a = api()
    if not a then return end
    if a.active and not a.active() then return end
    local hide = not a.flagOr("hideUnassigned", false)
    a.setFlag("hideUnassigned", hide)
    local msg = hide and "Cairn: sprites without a 3D model hidden" or "Cairn: sprites without a 3D model shown"
    log(msg)
    pcall(function()
        local p = getPlayer()
        if p and p.setHaloNote then p:setHaloNote(msg, 200, 200, 200, 300) end
    end)
end)

