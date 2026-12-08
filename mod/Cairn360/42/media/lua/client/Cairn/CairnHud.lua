-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn360 - small quality-of-life touches in game.

      Start in 3D      a save opens straight into your last 3D view (Options > Mods > Cairn360)
      View name        the name of the view shows for a moment when it changes (F7, the menu)
      Key tips         the first time you enter 3D, a short card lists Cairn's keys (once; the
                       Cairn menu can show it again)
      FPS counter      optional, in the corner of player 1's view

    Everything is drawn by one invisible UI element that never takes the mouse.
]]
require "ISUI/ISUIElement"

CairnHud = ISUIElement:derive("CairnHud")
CairnHud.instance = nil

local VIEW_NAMES = { iso = "3D Iso", third = "3D Iso", first = "First person", off = "3D off" }
local TOAST_MS, TIPS_MS = 1600, 14000
local FONT, BIG = UIFont.Small, UIFont.Medium or UIFont.Small

local function api() return CairnAPI end
local function now() return getTimestampMs() end
local function opt(id, def)
    if CairnOptions and CairnOptions.get then
        local ok, v = pcall(CairnOptions.get, id, def)
        if ok and v ~= nil then return v end
    end
    return def
end
local function textW(s, f) return getTextManager():MeasureStringX(f or FONT, s) end
local function fontH(f) return getTextManager():getFontHeight(f or FONT) end

-- player 1's part of the screen
local function view()
    local x, y, w, h = 0, 0, getCore():getScreenWidth(), getCore():getScreenHeight()
    pcall(function()
        local pw, ph = getPlayerScreenWidth(0), getPlayerScreenHeight(0)
        if pw and pw > 0 and ph and ph > 0 then
            x, y, w, h = getPlayerScreenLeft(0), getPlayerScreenTop(0), pw, ph
        end
    end)
    return x, y, w, h
end

local TIPS = {
    { "F7", "next view: 3D iso, off" },
    { "Hold F7", "the Cairn menu (settings, texture packs, sprites)" },
    { "[  ] / middle-click", "turn the 3D iso view (Backspace resets it)" },
    { "F8", "next shader pack (off, each pack, off)" },
    { "Ctrl+F7", "photo mode (Ctrl+Shift+F7 when AtomicsNature uses Ctrl+F7)" },
}

-- The element itself sits just off the screen's corner (so it can never be under the mouse);
-- everything is drawn at screen positions through these.
local OFF = -8

function CairnHud:new()
    local o = ISUIElement:new(OFF, OFF, 1, 1)
    setmetatable(o, self)
    self.__index = self
    o.lastMode = nil
    o.toast = nil
    o.toastAt = 0
    o.tipsAt = nil
    o.moveWithMouse = false
    return o
end

function CairnHud:onMouseDown() return false end
function CairnHud:onMouseUp() return false end
function CairnHud:onMouseMove() return false end
function CairnHud:onMouseWheel() return false end

function CairnHud:showTips()
    self.tipsAt = now()
end

function CairnHud:panel(x, y, w, h, a)
    self:drawRect(x, y, w, h, 0.72 * a, 0.045, 0.055, 0.075)
    self:drawRect(x, y, 3, h, a, 0.36, 0.86, 0.78)
end

function CairnHud:prerender()
    local a = api()
    if not a or not getPlayer() then return end
    -- the view changed: show its name
    local ok, mode = pcall(a.mode)
    mode = ok and mode or nil
    if mode and self.lastMode and mode ~= self.lastMode and opt("viewToast", true) == true then
        self.toast = VIEW_NAMES[mode] or mode
        self.toastAt = now()
    end
    -- first time in 3D: the key tips, once
    if mode and mode ~= "off" and (self.lastMode == "off" or self.lastMode == nil) and a.setting("tipsSeen") ~= "1" then
        a.setSetting("tipsSeen", "1")
        self:showTips()
    end
    self.lastMode = mode
    -- F8 switched the shader pack: show its name
    local okN, n = pcall(a.shaderToasts)
    if okN and n and self.lastShader and n ~= self.lastShader then
        local okS, s = pcall(a.shaderToast)
        s = okS and tostring(s or "") or ""
        self.toast = (s == "off" or s == "") and "Shader: off" or ("Shader: " .. s)
        self.toastAt = now()
    end
    if okN then self.lastShader = n end
end

function CairnHud:render()
    local a = api()
    if not a or not getPlayer() then return end
    -- photo mode: nothing of Cairn's on screen either (view name, key card, FPS counter)
    if a.photoMode then local ok, on = pcall(a.photoMode); if ok and on then return end end
    local vx, vy, vw, vh = view()
    vx, vy = vx - OFF, vy - OFF        -- screen -> this element's own coordinates
    local t = now()

    if self.toast then
        local age = t - self.toastAt
        if age > TOAST_MS then
            self.toast = nil
        else
            local k = math.min(1, age / 120) * math.min(1, (TOAST_MS - age) / 400)
            local w = textW(self.toast, BIG) + 40
            local h = fontH(BIG) + 14
            local x, y = vx + math.floor((vw - w) / 2), vy + math.floor(vh * 0.14)
            self:panel(x, y, w, h, k)
            self:drawTextCentre(self.toast, x + w / 2, y + 7, 0.93, 0.95, 0.97, k, BIG)
        end
    end

    if self.tipsAt then
        local age = t - self.tipsAt
        if age > TIPS_MS then
            self.tipsAt = nil
        else
            local k = math.min(1, age / 250) * math.min(1, (TIPS_MS - age) / 800)
            local lh = fontH() + 3
            local kw, dw = 0, 0
            for _, l in ipairs(TIPS) do kw = math.max(kw, textW(l[1])); dw = math.max(dw, textW(l[2])) end
            local w = kw + dw + 50
            local h = 34 + #TIPS * lh + 8
            local x, y = vx + 24, vy + vh - h - 90
            self:panel(x, y, w, h, k)
            self:drawText("Cairn360 keys", x + 16, y + 8, 0.36, 0.86, 0.78, k, FONT)
            for i, l in ipairs(TIPS) do
                local ly = y + 30 + (i - 1) * lh
                self:drawText(l[1], x + 16, ly, 1, 0.82, 0.45, k, FONT)
                self:drawText(l[2], x + 34 + kw, ly, 0.88, 0.9, 0.93, k, FONT)
            end
        end
    end

    if opt("showFps", false) == true then
        local okA, active = pcall(a.active)
        if okA and active then
            local fps = tonumber(a.fps and a.fps() or 0) or 0
            if fps > 0 then
                local s = fps .. " FPS"
                local w = textW(s) + 14
                local x = vx + 10
                local y = vy + 10
                self:drawRect(x, y, w, fontH() + 6, 0.55, 0.03, 0.04, 0.05)
                local r, g, b = 0.5, 0.88, 0.62
                if fps < 30 then r, g, b = 1, 0.55, 0.35 elseif fps < 50 then r, g, b = 1, 0.8, 0.4 end
                self:drawText(s, x + 7, y + 3, r, g, b, 1, FONT)
            end
        end
    end
end

function CairnHud.ensure()
    if CairnHud.instance then return CairnHud.instance end
    local ok, err = pcall(function()
        local h = CairnHud:new()
        h:initialise()
        h:addToUIManager()
        h:setAlwaysOnTop(true)
        CairnHud.instance = h
    end)
    if not ok then print("[Cairn] HUD failed: " .. tostring(err)) end
    return CairnHud.instance
end

-- Cairn menu / console: show the key card again
function Cairn_keyTips()
    local h = CairnHud.ensure()
    if h then h:showTips() end
end

-- ---------------------------------------------------------------- start in 3D

local startAt = nil
Events.OnGameStart.Add(function()
    -- a fresh element each game (the game clears its UI when it goes back to the main menu)
    if CairnHud.instance then
        pcall(function() CairnHud.instance:removeFromUIManager() end)
        CairnHud.instance = nil
    end
    CairnHud.ensure()
    startAt = getTimestampMs()
end)

Events.OnTick.Add(function()
    if not startAt then return end
    -- wait for the world to settle (the loading fade) before switching
    if getTimestampMs() - startAt < 1500 then return end
    startAt = nil
    if opt("startOverview", true) ~= true then return end
    local a = api()
    if not a or not getPlayer() then return end
    local ok, active = pcall(a.active)
    if ok and not active then
        pcall(a.setSetting, "lastView", "ISO")
        pcall(a.toggle)
        print("[Cairn] started in Isometric 3D (Options > Mods > Cairn360 > Start in Isometric 3D)")
    end
end)
