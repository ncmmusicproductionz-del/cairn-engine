-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    The setup screen (1.46): the first time the title screen opens with this version of Cairn360, before any
    world is made or loaded. Five short steps down the left: Welcome, Your PC, The look, The world, Controls.
    Nothing changes until a card, switch or button is pressed. Cairn menu > Engine > Show the welcome again.
]]
require "ISUI/ISUIElement"

CairnOnboarding = ISUIElement:derive("CairnOnboarding")

local PW, PH = 940, 580          -- the panel
local SIDE = 230                 -- the step list on its left
local COPPER = { 0.95, 0.60, 0.37 }
local TEXT = { 0.94, 0.93, 0.90 }
local DIM = { 0.66, 0.65, 0.62 }
local FAINT = { 0.45, 0.45, 0.44 }
local STEPS = { "Welcome", "Your PC", "The look", "The world", "Controls" }
local SEEN_KEY = "welcomed146"

-- the looks offered here: name in the Look tab, short line, three swatch colours (light, mid, shade)
local LOOKS = {
    { "Game", "The game's own picture", { 0.80, 0.78, 0.70 }, { 0.47, 0.50, 0.40 }, { 0.24, 0.25, 0.24 } },
    { "Crisp", "The game's colours, sharper", { 0.86, 0.84, 0.76 }, { 0.44, 0.52, 0.38 }, { 0.20, 0.22, 0.22 } },
    { "Golden", "Warm low sun, blue shade", { 0.98, 0.80, 0.52 }, { 0.62, 0.52, 0.34 }, { 0.20, 0.24, 0.34 } },
    { "Cinematic", "Filmic, warm highlights", { 0.93, 0.78, 0.60 }, { 0.42, 0.42, 0.36 }, { 0.12, 0.14, 0.16 } },
    { "Overcast", "Flat grey Kentucky day", { 0.74, 0.75, 0.75 }, { 0.48, 0.50, 0.47 }, { 0.30, 0.31, 0.31 } },
    { "Storybook", "Soft, warm and glowing", { 0.99, 0.88, 0.70 }, { 0.62, 0.62, 0.42 }, { 0.36, 0.30, 0.30 } },
}

-- the world switches: label, line, kind ("x" = Cairn flag, "c" = mod option), id, default
local WORLD = {
    { "Cairn360 engine roofs", "Real pitched roofs wearing each building's own roof art, with shingle rows, ridge caps and chimneys.", "x", "engineRoofs", true },
    { "Doors that swing", "Doors turn on their hinges when opened or shut, instead of snapping.", "x", "doorSwing", true },
    { "Sun shadows", "Soft sun shadows in the iso view. Costs the most of these; your PC setting picks it for you.", "x", "isoShadows", false },
    { "Contact shadows", "Soft shade where walls and fences meet the ground. Free once the world is built.", "x", "bakedAo", false },
    { "Curbs", "Roads sit a little below the grass and sidewalks, with a concrete curb along the edge.", "x", "curbs", false },
    { "Start every game in 3D", "Off: the game's own view until you press F7.", "c", "startOverview", true },
}

local KEYS = {
    { "F7", "3D on or off" },
    { "Hold F7", "The Cairn menu: looks, graphics, world, performance" },
    { "Middle mouse drag", "Turn the view to any angle" },
    { "[   ]", "Turn the view in steps" },
    { "Backspace", "Put the view back the way the game faces" },
    { "Ctrl+F9", "Ticket desk: screenshot, draw on it, say what to fix" },
}

local function api() return CairnAPI end
local function setting(k, v) local a = api(); if a and a.setSetting then pcall(a.setSetting, k, v) end end
local function getSetting(k) local a = api(); if a and a.setting then local ok, v = pcall(a.setting, k); if ok then return v end end end
local function flag(id, def) local a = api(); if a and a.flagOr then local ok, v = pcall(a.flagOr, id, def); if ok then return v == true end end return def end
local function setFlag(id, v) local a = api(); if a and a.setFlag then pcall(a.setFlag, id, v == true) end end
local function opt(id, def) if CairnOptions and CairnOptions.get then local ok, v = pcall(CairnOptions.get, id, def); if ok then return v == true end end return def end
local function setOpt(id, v) if CairnOptions and CairnOptions.set then pcall(CairnOptions.set, id, v) end end

function CairnOnboarding:new()
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local o = ISUIElement:new(0, 0, sw, sh)
    setmetatable(o, self)
    self.__index = self
    o.step = 1
    o.hits = {}
    o.px, o.py = math.floor((sw - PW) / 2), math.floor((sh - PH) / 2)
    o.tierPicked = nil
    o.lookPicked = tostring(getSetting("isoLook") or "game")
    o.opened = getTimestampMs()
    return o
end

-- ---------------------------------------------------------------- drawing helpers (panel coordinates)

function CairnOnboarding:rect(x, y, w, h, a, c) self:drawRect(self.px + x, self.py + y, w, h, a, c[1], c[2], c[3]) end
function CairnOnboarding:frame(x, y, w, h, a, c) self:drawRectBorder(self.px + x, self.py + y, w, h, a, c[1], c[2], c[3]) end
function CairnOnboarding:text(s, x, y, c, font, a) self:drawText(tostring(s), self.px + x, self.py + y, c[1], c[2], c[3], a or 1, font or UIFont.Small) end
function CairnOnboarding:textR(s, x, y, c, font) self:drawTextRight(tostring(s), self.px + x, self.py + y, c[1], c[2], c[3], 1, font or UIFont.Small) end
function CairnOnboarding:textC(s, x, y, c, font) self:drawTextCentre(tostring(s), self.px + x, self.py + y, c[1], c[2], c[3], 1, font or UIFont.Small) end

function CairnOnboarding:hot(x, y, w, h)
    local mx, my = self:getMouseX() - self.px, self:getMouseY() - self.py
    return mx >= x and mx < x + w and my >= y and my < y + h
end

function CairnOnboarding:hit(x, y, w, h, fn) table.insert(self.hits, { self.px + x, self.py + y, w, h, fn }) end

-- wrapped text, returns the y under it
function CairnOnboarding:para(s, x, y, w, c, font)
    font = font or UIFont.Small
    local tm, lh = getTextManager(), getTextManager():getFontHeight(font) + 3
    local line = ""
    for word in tostring(s):gmatch("%S+") do
        local test = line == "" and word or (line .. " " .. word)
        if tm:MeasureStringX(font, test) > w and line ~= "" then
            self:text(line, x, y, c or DIM, font); y = y + lh; line = word
        else line = test end
    end
    if line ~= "" then self:text(line, x, y, c or DIM, font); y = y + lh end
    return y
end

function CairnOnboarding:button(label, x, y, w, primary, fn)
    local h = 34
    local hot = self:hot(x, y, w, h)
    if primary then
        self:rect(x, y, w, h, 1, hot and { 1.0, 0.68, 0.45 } or COPPER)
        self:textC(label, x + w / 2, y + 8, { 0.10, 0.08, 0.07 }, UIFont.Small)
    else
        self:rect(x, y, w, h, 1, hot and { 0.24, 0.24, 0.25 } or { 0.17, 0.17, 0.18 })
        self:frame(x, y, w, h, 1, { 0.30, 0.30, 0.31 })
        self:textC(label, x + w / 2, y + 8, TEXT, UIFont.Small)
    end
    self:hit(x, y, w, h, fn)
end

function CairnOnboarding:check(x, y, w, on, label, line, fn)
    local h = 50
    local hot = self:hot(x, y, w, h)
    if hot then self:rect(x - 8, y - 4, w + 16, h, 0.6, { 0.16, 0.16, 0.17 }) end
    self:rect(x, y + 2, 20, 20, 1, on and COPPER or { 0.20, 0.20, 0.21 })
    self:frame(x, y + 2, 20, 20, 1, on and COPPER or { 0.36, 0.36, 0.37 })
    if on then self:rect(x + 6, y + 8, 8, 8, 1, { 0.10, 0.08, 0.07 }) end
    self:text(label, x + 32, y + 2, TEXT, UIFont.Small)
    self:para(line, x + 32, y + 21, w - 40, FAINT)
    self:hit(x - 8, y - 4, w + 16, h, fn)
end

-- ---------------------------------------------------------------- steps

function CairnOnboarding:stepWelcome(x, y, w, by)
    self:text("Real 3D for Project Zomboid", x, y, TEXT, UIFont.Large)
    y = self:para("Cairn360 draws Knox County in real 3D from the isometric view you already play in. The world, the people and the cars all come from your own game, so every mod that changes them shows up as it is.", x, y + 44, w, DIM, UIFont.Medium)
    y = self:para("Turn the camera to any angle and the game turns with it: walking, aiming, clicking and right-click menus all follow the view.", x, y + 14, w, DIM, UIFont.Medium)
    y = self:para("This takes about a minute. Everything here can be changed later in the Cairn menu (hold F7).", x, y + 14, w, FAINT)
    if CairnOnboarding.art == nil then CairnOnboarding.art = getTexture("media/textures/cairn/ui/news_banner.png") or false end
    if CairnOnboarding.art then
        local ah = math.min(by - y - 30, math.floor(w * 0.3))
        if ah > 60 then self:drawTextureScaledAspect(CairnOnboarding.art, self.px + x, self.py + y + 14, w, ah, 1, 1, 1, 1) end
    end
    self:button("Set it up", x, by, 200, true, function() self.step = 2 end)
    self:button("Skip, use the defaults", x + 216, by, 220, false, function() self:finish() end)
end

function CairnOnboarding:stepPc(x, y, w, by)
    self:text("Your PC", x, y, TEXT, UIFont.Large)
    local info
    pcall(function() info = CairnOptions and CairnOptions.pcInfo and CairnOptions.pcInfo() end)
    if not info then
        self:para("Reading your graphics card...", x, y + 44, w, FAINT)
        self:button("Next", x + w - 160, by, 160, false, function() self.step = 3 end)
        return
    end
    local rec = info.tier or 3
    self.tierPicked = self.tierPicked or rec
    local gpu = tostring(info.gpu or ""):gsub("/.*$", "")
    self:text(gpu ~= "" and gpu or "Graphics card", x, y + 44, COPPER, UIFont.Medium)
    local mem = {}
    if (info.vram or -1) > 0 then table.insert(mem, string.format("%.0f GB video memory", info.vram / 1024)) end
    if (info.threads or 0) > 0 then table.insert(mem, info.threads .. " CPU threads") end
    if (info.ram or -1) > 0 then table.insert(mem, string.format("%.0f GB memory", info.ram / 1024)) end
    self:text(table.concat(mem, "   "), x, y + 70, FAINT)
    local names = (CairnOptions and CairnOptions.TIER_NAMES) or { "Potato", "Low", "Balanced", "High", "Ultra" }
    local lines = { "Lightest: for old laptops", "Simple 3D, steady frames", "3D props, contact shade", "Sun shadows, more detail", "Everything, far view" }
    local cw, gap, cy = math.floor((w - 4 * 10) / 5), 10, y + 110
    for i = 1, 5 do
        local cx = x + (i - 1) * (cw + gap)
        local picked, hot = self.tierPicked == i, self:hot(cx, cy, cw, 176)
        self:rect(cx, cy, cw, 176, 1, picked and { 0.22, 0.17, 0.13 } or (hot and { 0.17, 0.17, 0.18 } or { 0.13, 0.13, 0.14 }))
        self:frame(cx, cy, cw, 176, 1, picked and COPPER or { 0.26, 0.26, 0.27 })
        -- a bar that fills with the mode
        for b = 1, 5 do
            self:rect(cx + 14 + (b - 1) * 14, cy + 20 + (5 - b) * 6, 10, 12 + (b - 1) * 6, 1, b <= i and (picked and COPPER or DIM) or { 0.24, 0.24, 0.25 })
        end
        self:text(names[i] or ("Mode " .. i), cx + 14, cy + 66, picked and TEXT or DIM, UIFont.Medium)
        self:para(lines[i], cx + 14, cy + 92, cw - 24, FAINT)
        if i == rec then
            self:rect(cx + 14, cy + 146, cw - 28, 1, 1, { 0.26, 0.26, 0.27 })
            self:text("Recommended", cx + 14, cy + 152, DIM, UIFont.Small)
        end
        self:hit(cx, cy, cw, 176, function() self.tierPicked = i end)
    end
    self:para("Cairn watches your frame rate for the first minutes of play and steps down if your PC struggles.", x, cy + 194, w, FAINT)
    self:button("Use " .. tostring(names[self.tierPicked] or "this"), x, by, 220, true, function()
        pcall(function() CairnOptions.applyTier(self.tierPicked, true, "welcome") end)
        self.step = 3
    end)
    self:button("Keep my settings", x + w - 180, by, 180, false, function() self.step = 3 end)
end

function CairnOnboarding:stepLook(x, y, w, by)
    self:text("The look", x, y, TEXT, UIFont.Large)
    self:para("How the light and colour of the 3D view feel. Game keeps Project Zomboid's own picture. There are more Looks in the Cairn menu.", x, y + 44, w, DIM)
    local cols, gap = 3, 14
    local cw, ch = math.floor((w - (cols - 1) * gap) / cols), 112
    for i, l in ipairs(LOOKS) do
        local cx, cy = x + ((i - 1) % cols) * (cw + gap), y + 96 + math.floor((i - 1) / cols) * (ch + gap)
        local key = l[1] == "Game" and "game" or l[1]
        local picked, hot = self.lookPicked == key, self:hot(cx, cy, cw, ch)
        self:rect(cx, cy, cw, ch, 1, picked and { 0.22, 0.17, 0.13 } or (hot and { 0.17, 0.17, 0.18 } or { 0.13, 0.13, 0.14 }))
        self:frame(cx, cy, cw, ch, 1, picked and COPPER or { 0.26, 0.26, 0.27 })
        -- three swatches: sunlit, mid, shade
        local sw = math.floor((cw - 28) / 3)
        for s = 1, 3 do self:rect(cx + 14 + (s - 1) * sw, cy + 14, sw - 2, 38, 1, l[2 + s]) end
        self:text(l[1], cx + 14, cy + 62, picked and TEXT or DIM, UIFont.Medium)
        self:text(l[2], cx + 14, cy + 86, FAINT)
        self:hit(cx, cy, cw, ch, function()
            self.lookPicked = key
            pcall(function() CairnLooks.apply(l[1]) end)
        end)
    end
    self:button("Next", x, by, 200, true, function() self.step = 4 end)
    self:button("Back", x + w - 140, by, 140, false, function() self.step = 2 end)
end

function CairnOnboarding:stepWorld(x, y, w, by)
    self:text("The world", x, y, TEXT, UIFont.Large)
    for i, s in ipairs(WORLD) do
        local cx, cy = x, y + 58 + (i - 1) * 62
        local on
        if s[3] == "x" then on = flag(s[4], s[5]) else on = opt(s[4], s[5]) end
        self:check(cx, cy, w, on, s[1], s[2], function()
            if s[3] == "x" then setFlag(s[4], not on) else setOpt(s[4], not on) end
        end)
    end
    self:button("Next", x, by, 200, true, function() self.step = 5 end)
    self:button("Back", x + w - 140, by, 140, false, function() self.step = 3 end)
end

function CairnOnboarding:stepControls(x, y, w, by)
    self:text("Controls", x, y, TEXT, UIFont.Large)
    y = self:para("Play with the game's own keys. When the view is turned, walking, aiming, clicks and right-click menus all follow the camera, so up on the screen is always up.", x, y + 44, w, DIM)
    y = y + 14
    for _, k in ipairs(KEYS) do
        local kw = getTextManager():MeasureStringX(UIFont.Small, k[1]) + 20
        self:rect(x, y, kw, 24, 1, { 0.18, 0.18, 0.19 })
        self:frame(x, y, kw, 24, 1, { 0.34, 0.34, 0.35 })
        self:text(k[1], x + 10, y + 4, COPPER)
        self:text(k[2], x + 190, y + 4, DIM)
        y = y + 34
    end
    self:button("Start playing", x, by, 220, true, function() self:finish() end)
    self:button("Back", x + w - 140, by, 140, false, function() self.step = 4 end)
end

-- ---------------------------------------------------------------- the panel

function CairnOnboarding:finish()
    setting(SEEN_KEY, "1")
    setting("welcomedOnMenu", "1")
    self:setVisible(false)
    self:removeFromUIManager()
    CairnOnboarding.instance = nil
end

function CairnOnboarding:render()
    self.hits = {}
    -- fade in, and darken the title screen behind
    local t = math.min(1, (getTimestampMs() - (self.opened or 0)) / 250)
    self:drawRect(0, 0, self.width, self.height, 0.72 * t, 0.02, 0.02, 0.025)
    self:rect(0, 0, PW, PH, 0.99, { 0.075, 0.078, 0.082 })
    self:frame(0, 0, PW, PH, 1, { 0.20, 0.20, 0.21 })
    -- the step list
    self:rect(0, 0, SIDE, PH, 1, { 0.055, 0.057, 0.06 })
    self:rect(0, 0, PW, 3, 1, COPPER)
    self:text("CAIRN", 28, 26, TEXT, UIFont.Large)
    self:text("360", 28 + getTextManager():MeasureStringX(UIFont.Large, "CAIRN"), 26, COPPER, UIFont.Large)
    local ver = "" ; pcall(function() ver = tostring(CairnAPI.version and CairnAPI.version() or "") end)
    self:text(ver ~= "" and ("Isometric 3D   " .. ver) or "Isometric 3D", 28, 62, FAINT)
    for i, name in ipairs(STEPS) do
        local sy = 120 + (i - 1) * 46
        local cur, done = i == self.step, i < self.step
        if cur then self:rect(0, sy - 8, SIDE, 38, 1, { 0.12, 0.10, 0.09 }); self:rect(0, sy - 8, 3, 38, 1, COPPER) end
        self:rect(28, sy + 2, 18, 18, 1, (cur or done) and COPPER or { 0.20, 0.20, 0.21 })
        if done then self:rect(33, sy + 7, 8, 8, 1, { 0.1, 0.08, 0.07 })
        else self:textC(tostring(i), 37, sy + 2, cur and { 0.1, 0.08, 0.07 } or FAINT) end
        self:text(name, 60, sy + 2, cur and TEXT or (done and DIM or FAINT), UIFont.Medium)
        if done or cur then self:hit(0, sy - 8, SIDE, 38, function() self.step = i end) end
    end
    self:para("Hold F7 in a game for the Cairn menu. Everything here is in it too.", 28, PH - 70, SIDE - 50, FAINT)
    -- the step itself
    local x, y, w, by = SIDE + 44, 40, PW - SIDE - 88, PH - 70
    if self.step == 1 then self:stepWelcome(x, y, w, by)
    elseif self.step == 2 then self:stepPc(x, y, w, by)
    elseif self.step == 3 then self:stepLook(x, y, w, by)
    elseif self.step == 4 then self:stepWorld(x, y, w, by)
    else self:stepControls(x, y, w, by) end
end

function CairnOnboarding:onMouseDown(x, y)
    for _, hit in ipairs(self.hits) do
        if x >= hit[1] and x < hit[1] + hit[3] and y >= hit[2] and y < hit[2] + hit[4] then
            pcall(hit[5])
            return true
        end
    end
    return true
end

function CairnOnboarding:onMouseWheel() return true end

function CairnOnboarding.show()
    if CairnOnboarding.instance then return end
    local p = CairnOnboarding:new()
    p:initialise()
    p:addToUIManager()
    p:setAlwaysOnTop(true)
    CairnOnboarding.instance = p
end

local function offer()
    local a = api()
    if a and a.setting and tostring(a.setting(SEEN_KEY)) ~= "1" then
        -- read the PC now, so step 2 can recommend settings before any game loads
        if a.probePc then pcall(a.probePc) end
        CairnOnboarding.show()
    end
end

-- once: everyone moves to the automatic setup (it can be switched off in the Engine tab)
local function automate()
    local a = api()
    if not (a and a.setting and a.setSetting) or tostring(a.setting("autoSetup144")) == "1" then return end
    a.setSetting("autoSetup144", "1")
    a.setSetting("autoTune", "true")
    a.setSetting("calmRebuild", "true")
    a.setSetting("renderScalePct", "100")
    a.setSetting("lastView", "ISO")
end
Events.OnMainMenuEnter.Add(automate)
Events.OnGameStart.Add(automate)

-- on the title screen, before a world is made or loaded, so the settings are ready for it
Events.OnMainMenuEnter.Add(offer)
