-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    The graphics profiler: a small card in the top-left corner while the 3D view is on, with the
    frame time graph, the graphics card's time, render scale and memory. Engine tab > Profiler.
]]
require "ISUI/ISUIElement"

CairnProfiler = ISUIElement:derive("CairnProfiler")

local W, H, GRAPH_H, SAMPLES = 260, 180, 44, 120
local COPPER = { 0.95, 0.60, 0.37 }

function CairnProfiler:new()
    local o = ISUIElement:new(16, 60, W, H)
    setmetatable(o, self)
    self.__index = self
    o.samples = {}
    return o
end

local function number(a, name)
    local f = a and a[name]
    if not f then return 0 end
    local ok, v = pcall(f)
    return ok and tonumber(v) or 0
end

function CairnProfiler:line(label, value, y, r, g, b)
    self:drawText(label, 10, y, 0.6, 0.6, 0.58, 1, UIFont.Small)
    self:drawTextRight(value, W - 10, y, r or 0.96, g or 0.95, b or 0.93, 1, UIFont.Small)
end

function CairnProfiler:render()
    local a = CairnAPI
    local mode = a and a.mode and tostring(a.mode()) or "off"
    if not (a and a.flagOr and a.flagOr("profiler", false)) or mode == "off" then return end
    local ms = number(a, "frameMs")
    if ms > 0 then
        table.insert(self.samples, ms)
        if #self.samples > SAMPLES then table.remove(self.samples, 1) end
    end
    self:drawRect(0, 0, W, H, 0.84, 0.075, 0.078, 0.082)
    self:drawRect(0, 0, 3, H, 1, COPPER[1], COPPER[2], COPPER[3])
    local fps = number(a, "fps")
    local good = fps >= 50
    self:drawText(fps .. " FPS", 10, 6, good and 0.55 or 1, good and 0.86 or 0.55, good and 0.60 or 0.42, 1, UIFont.Medium)
    self:drawTextRight(string.format("%.1f ms", ms), W - 10, 10, 0.96, 0.95, 0.93, 1, UIFont.Small)
    -- the graph: 33 ms is its top; the line marks 60 FPS
    local gy, gw = 32, W - 20
    self:drawRect(10, gy, gw, GRAPH_H, 0.8, 0.125, 0.128, 0.132)
    self:drawRect(10, gy + GRAPH_H - math.floor(GRAPH_H * 16.7 / 33), gw, 1, 0.5, 0.52, 0.52, 0.51)
    local bar = gw / SAMPLES
    for i, v in ipairs(self.samples) do
        local h = math.min(GRAPH_H, math.max(1, GRAPH_H * v / 33))
        local slow = v > 25
        self:drawRect(10 + (i - 1) * bar, gy + GRAPH_H - h, math.max(1, bar), h, 0.9, slow and 1 or COPPER[1], slow and 0.45 or COPPER[2], slow and 0.35 or COPPER[3])
    end
    local y = gy + GRAPH_H + 4
    self:line("Graphics card", string.format("%.1f ms", number(a, "gpuMs")), y)
    local cpu = math.max(0, ms - number(a, "gpuMs"))
    self:line("Processor and waiting", string.format("%.1f ms", cpu), y + 48, cpu > number(a, "gpuMs") and 0.98 or 0.96, cpu > number(a, "gpuMs") and 0.78 or 0.95, cpu > number(a, "gpuMs") and 0.42 or 0.93)
    self:line("World building", string.format("%.1f ms", number(a, "worldBuildMs")), y + 64)
    local skipped = a.flagOr and a.flagOr("skip2d", false)
    self:line(skipped and "Game's 2D world (skipped)" or "Game's 2D world", string.format("%.1f ms", number(a, "gameWorldMs")), y + 80)
    self:line("Render scale", math.floor(number(a, "renderScaleNow") * 100 + 0.5) .. "%", y + 16)
    local rt = getRuntime and getRuntime()
    if rt then
        local used = (rt:totalMemory() - rt:freeMemory()) / 1073741824
        self:line("Game memory", string.format("%.1f GB", used), y + 32)
    end
end

Events.OnGameStart.Add(function()
    if CairnProfiler.instance then return end
    local p = CairnProfiler:new()
    p:initialise()
    p:addToUIManager()
    function p:isMouseOver() return false end
    CairnProfiler.instance = p
end)
