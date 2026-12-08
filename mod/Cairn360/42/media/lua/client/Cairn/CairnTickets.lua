-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn ticket desk.  Ctrl+F9 (or "Report something to fix" in the Cairn menu):

      1. the frame on screen is saved as a screenshot (UI included)
      2. the game pauses and the screen becomes a drawing board:
           left-drag   draw around what needs work (copper pen)
           right-click undo the last mark          Clear  remove all marks
      3. type what you want fixed and press Send (or Ctrl+Enter); Cancel / Escape throws it away

    Saved in Zomboid\cairn\tickets\:  <id>.png (plain), <id>_marked.png (with your marks),
    <id>.txt (your note + where you were, view, mods), and a one-line entry in index.txt.
    F9 alone stays Ashborne's ticket desk.
]]
require "ISUI/ISPanel"
require "ISUI/ISButton"
require "ISUI/ISTextEntryBox"

CairnTickets = CairnTickets or {}
CairnFP = CairnFP or {}   -- shared cursor state (CairnOptions frees the mouse while a ticket is open)
local T = CairnTickets
local COPPER = { 0.95, 0.60, 0.37 }
local KEY_F9 = 67

local function api() return CairnAPI end

-- ---------------------------------------------------------------- context written with the ticket
local function context()
    local out = {}
    local function add(k, v) out[#out + 1] = tostring(k) .. ": " .. tostring(v) end
    add("time", getTimestamp and getTimestamp() or "")
    pcall(function()
        local p = getPlayer()
        if p then add("player_xyz", string.format("%.2f, %.2f, %.2f", p:getX(), p:getY(), p:getZ())) end
        local gt = getGameTime()
        if gt then add("game_day", gt:getDay()); add("time_of_day", string.format("%.2f", gt:getTimeOfDay())) end
    end)
    pcall(function()
        local a = api()
        if a then
            add("cairn_version", a.version and a.version() or "?")
            add("cairn_3d_on", a.active and tostring(a.active()) or "?")
            if a.viewName then add("cairn_view", a.viewName()) end
            if a.timing then add("cairn_timing", a.timing()) end
        end
    end)
    pcall(function()
        add("screen", getCore():getScreenWidth() .. "x" .. getCore():getScreenHeight())
        local mods = getActivatedMods()
        local names = {}
        for i = 0, mods:size() - 1 do names[#names + 1] = tostring(mods:get(i)) end
        add("mods", table.concat(names, ", "))
    end)
    return table.concat(out, "\n")
end

-- ---------------------------------------------------------------- drawing board
local Board = ISPanel:derive("CairnTicketBoard")

function Board:new(id)
    local w, h = getCore():getScreenWidth(), getCore():getScreenHeight()
    local o = ISPanel.new(self, 0, 0, w, h)
    o.id = id
    o.background = false
    o.moveWithMouse = false
    o.strokes = {}
    o.cur = nil
    return o
end

function Board:createChildren()
    local bw, bh = math.min(760, self.width - 40), 150
    local bx, by = math.floor((self.width - bw) / 2), self.height - bh - 24
    self.bar = { x = bx, y = by, w = bw, h = bh }
    self.entry = ISTextEntryBox:new("", bx + 12, by + 34, bw - 24, 70)
    self.entry:initialise()
    self.entry:instantiate()
    self.entry:setMultipleLine(true)
    self.entry:setMaxLines(6)
    self:addChild(self.entry)
    local function btn(x, label, fn, ico)
        local b = ISButton:new(x, by + bh - 36, 96, 26, label, self, fn)
        b:initialise(); b:instantiate()
        local t = ico and getTexture("media/textures/cairn/ui/ico_" .. ico .. ".png")
        if t then b:setImage(t); b:forceImageSize(18, 18) end
        b.backgroundColor = { r = 0.18, g = 0.18, b = 0.19, a = 1 }
        b.backgroundColorMouseOver = { r = 0.66, g = 0.39, b = 0.24, a = 1 }
        b.borderColor = { r = 0.35, g = 0.35, b = 0.35, a = 1 }
        self:addChild(b)
        return b
    end
    self.send = btn(bx + bw - 108, "Send", Board.onSend, "send")
    btn(bx + bw - 212, "Cancel", Board.onCancel)
    btn(bx + 12, "Clear marks", Board.onClear, "undo")
    self.entry:focus()
end

local function inBar(self, x, y)
    local b = self.bar
    return b and x >= b.x and x <= b.x + b.w and y >= b.y and y <= b.y + b.h
end

function Board:onMouseDown(x, y)
    if inBar(self, x, y) then return false end
    self.cur = { { x, y } }
    table.insert(self.strokes, self.cur)
    return true
end
function Board:onMouseMove(dx, dy)
    if not self.cur then return end
    local x, y = self:getMouseX(), self:getMouseY()
    local last = self.cur[#self.cur]
    if math.abs(x - last[1]) + math.abs(y - last[2]) >= 3 then table.insert(self.cur, { x, y }) end
end
function Board:onMouseMoveOutside(dx, dy) self:onMouseMove(dx, dy) end
function Board:onMouseUp() self.cur = nil; return true end
function Board:onMouseUpOutside() self.cur = nil end
function Board:onRightMouseDown(x, y)
    if inBar(self, x, y) then return false end
    table.remove(self.strokes)
    return true
end

local function seg(self, x1, y1, x2, y2, s, a, r, g, b)
    local n = math.max(1, math.floor(math.max(math.abs(x2 - x1), math.abs(y2 - y1)) / 2))
    for i = 0, n do
        local t = i / n
        self:drawRect(x1 + (x2 - x1) * t - s / 2, y1 + (y2 - y1) * t - s / 2, s, s, a, r, g, b)
    end
end

function Board:prerender()
    -- frame and hint
    local w, h = self.width, self.height
    self:drawRect(0, 0, w, 3, 1, COPPER[1], COPPER[2], COPPER[3])
    self:drawRect(0, h - 3, w, 3, 1, COPPER[1], COPPER[2], COPPER[3])
    self:drawRect(0, 0, 3, h, 1, COPPER[1], COPPER[2], COPPER[3])
    self:drawRect(w - 3, 0, 3, h, 1, COPPER[1], COPPER[2], COPPER[3])
    local hint = "TICKET  -  draw around what needs fixing (left-drag), right-click undoes a mark"
    local tw = getTextManager():MeasureStringX(UIFont.Medium, hint)
    self:drawRect(w / 2 - tw / 2 - 40, 10, tw + 54, 30, 0.85, 0.06, 0.06, 0.07)
    self.pen = self.pen or getTexture("media/textures/cairn/ui/ico_pen.png") or false
    if self.pen then self:drawTextureScaled(self.pen, w / 2 - tw / 2 - 32, 13, 24, 24, 1, 1, 1, 1) end
    self:drawText(hint, w / 2 - tw / 2, 14, COPPER[1], COPPER[2], COPPER[3], 1, UIFont.Medium)
    -- marks
    for _, s in ipairs(self.strokes) do
        for i = 2, #s do seg(self, s[i - 1][1], s[i - 1][2], s[i][1], s[i][2], 7, 0.65, 0, 0, 0) end
    end
    for _, s in ipairs(self.strokes) do
        if #s == 1 then seg(self, s[1][1], s[1][2], s[1][1], s[1][2], 5, 1, COPPER[1], COPPER[2], COPPER[3]) end
        for i = 2, #s do seg(self, s[i - 1][1], s[i - 1][2], s[i][1], s[i][2], 4, 1, COPPER[1], COPPER[2], COPPER[3]) end
    end
    -- the note bar
    local b = self.bar
    self:drawRect(b.x, b.y, b.w, b.h, 0.94, 0.06, 0.06, 0.07)
    self:drawRect(b.x, b.y, b.w, 3, 1, COPPER[1], COPPER[2], COPPER[3])
    self:drawText("What do you want fixed?", b.x + 12, b.y + 10, 0.96, 0.95, 0.93, 1, UIFont.Small)
    self:drawTextRight(#self.strokes .. " mark(s)   Ctrl+Enter sends   Esc cancels", b.x + b.w - 12, b.y + 10, 0.6, 0.6, 0.58, 1, UIFont.Small)
end

function Board:strokeString()
    local parts = {}
    for _, s in ipairs(self.strokes) do
        local pts = {}
        for _, p in ipairs(s) do pts[#pts + 1] = math.floor(p[1]) .. "," .. math.floor(p[2]) end
        parts[#parts + 1] = table.concat(pts, ";")
    end
    return table.concat(parts, "|")
end

function Board:onClear() self.strokes = {} end
function Board:onCancel() T.close(false) end
function Board:onSend()
    local text = self.entry and self.entry:getText() or ""
    local a = api()
    local folder = a and a.ticketSave and a.ticketSave(self.id, text, self:strokeString(), context(), self.width, self.height) or ""
    T.close(true, folder)
end

-- ---------------------------------------------------------------- open / close
local wasSpeed = nil
local function pause(on)
    if isClient() then return end      -- never pause a multiplayer game
    if on then
        wasSpeed = getGameSpeed and getGameSpeed() or 1
        if setGameSpeed then pcall(setGameSpeed, 0) end
    elseif wasSpeed ~= nil then
        if setGameSpeed then pcall(setGameSpeed, wasSpeed > 0 and wasSpeed or 1) end
        wasSpeed = nil
    end
end

local grabId, grabAt, askedAt = nil, 0, 0

function T.open()
    if T.board or grabId then return end
    local a = api()
    if not (a and a.ticketShot) then
        local p = getPlayer()
        if p then p:Say("Cairn ticket desk needs Cairn's Java part (ZombieBuddy).") end
        return
    end
    grabId = "cairn_" .. os.date("%Y%m%d_%H%M%S")
    askedAt = 0
end

-- the grab is queued after the UI has been drawn, so the picture is exactly what was on screen
Events.OnPostUIDraw.Add(function()
    if not grabId or askedAt > 0 then return end
    pcall(api().ticketShot, grabId)
    askedAt = getTimestampMs()
end)

Events.OnTick.Add(function()
    if not grabId or askedAt == 0 then return end
    local st = tostring(api().ticketState(grabId) or "")
    if st == "ok" or st:sub(1, 4) == "fail" or getTimestampMs() - askedAt > 8000 then
        if st ~= "ok" then print("[Cairn] ticket screenshot: " .. st .. " (the note is still saved)") end
        T.board = Board:new(grabId)
        grabId = nil
        T.board:initialise()
        T.board:addToUIManager()
        T.board:bringToTop()
        CairnFP.ticketOpen = true
        pause(true)
    end
end)

function T.close(sent, folder)
    if T.board then
        T.board:setVisible(false)
        T.board:removeFromUIManager()
        T.board = nil
    end
    CairnFP.ticketOpen = false
    pause(false)
    local p = getPlayer()
    if p and sent then
        pcall(function() HaloTextHelper.addText(p, "Ticket saved" .. (folder ~= "" and (" in " .. folder) or "")) end)
    end
end

Events.OnKeyPressed.Add(function(key)
    if T.board then
        if key == Keyboard.KEY_ESCAPE then T.close(false)
        elseif key == Keyboard.KEY_RETURN and (isKeyDown(Keyboard.KEY_LCONTROL) or isKeyDown(Keyboard.KEY_RCONTROL)) then T.board:onSend() end
        return
    end
    if key == KEY_F9 and (isKeyDown(Keyboard.KEY_LCONTROL) or isKeyDown(Keyboard.KEY_RCONTROL)) then T.open() end
end)
