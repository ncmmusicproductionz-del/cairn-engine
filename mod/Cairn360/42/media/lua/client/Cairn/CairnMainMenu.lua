-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
--[[
    Cairn360 - the panel on the game's main menu (title screen).

      Scan System       reads the graphics card, video memory, CPU and RAM again and sets the
                        performance mode it recommends for this PC
      Performance mode  a dropdown: Auto (recommended), Potato, Low, Balanced, High, Ultra.
                        Picking one sets Cairn's options at once (the same ones as Options > Mods
                        and the Cairn menu in game) and saves them.
      Cairn menu        every setting (the in-game Cairn menu, hold F7)

    The panel sits in the bottom-right corner while the title screen's buttons are showing, and
    steps out of the way for the game's own sub-screens (options, mods, load game...).
]]
require "ISUI/ISUIElement"

CairnMainMenu = ISUIElement:derive("CairnMainMenu")
CairnMainMenu.instance = nil

local O = function() return CairnOptions end
local function api() return CairnAPI end
local function now() return getTimestampMs() end

local FONT = UIFont.Small
local BIG = UIFont.Medium or UIFont.Small
local PW, PAD, ROW = 420, 12, 24
local SCAN_MIN_MS = 1400

local C = {
    bg      = { 0.045, 0.055, 0.075, 0.90 },
    edge    = { 0.26, 0.31, 0.38, 0.85 },
    accent  = { 0.36, 0.86, 0.78, 1.00 },
    accDim  = { 0.20, 0.46, 0.43, 1.00 },
    button  = { 0.13, 0.16, 0.21, 1.00 },
    btnHot  = { 0.20, 0.42, 0.42, 1.00 },
    field   = { 0.10, 0.12, 0.16, 1.00 },
    text    = { 0.93, 0.95, 0.97, 1.00 },
    dim     = { 0.62, 0.67, 0.74, 1.00 },
    faint   = { 0.44, 0.48, 0.55, 1.00 },
    warn    = { 1.00, 0.72, 0.36, 1.00 },
    good    = { 0.50, 0.88, 0.62, 1.00 },
}
-- follow the Cairn menu's theme (PZ3DRenderFrameworkUI sets CairnMenuTheme), keeping this card's own names
local THEME_MAP = { bg = "bg", edge = "border", accent = "accent", accDim = "accentDim", button = "button", btnHot = "buttonHot",
    field = "frame", text = "text", dim = "dim", faint = "faint", warn = "warn", good = "good" }
local function syncTheme()
    local T = CairnMenuTheme
    if type(T) ~= "table" then return end
    for mine, theirs in pairs(THEME_MAP) do
        local src, dst = T[theirs], C[mine]
        if src and dst then dst[1], dst[2], dst[3] = src[1], src[2], src[3] end
    end
end
local MODE_COLORS = { { 1.00, 0.62, 0.36, 1 }, { 1.00, 0.80, 0.42, 1 }, { 0.93, 0.95, 0.97, 1 }, { 0.50, 0.88, 0.62, 1 }, { 0.36, 0.86, 0.78, 1 } }

local function fontH(f) return getTextManager():getFontHeight(f or FONT) end
local function textW(s, f) return getTextManager():MeasureStringX(f or FONT, s) end
local function fit(s, w, f)
    s = tostring(s or "")
    if textW(s, f) <= w then return s end
    while #s > 1 and textW(s .. "...", f) > w do s = s:sub(1, -2) end
    return s .. "..."
end

-- Splits text into lines no wider than w.
local function wrap(text, w, f)
    local lines, line = {}, ""
    for word in string.gmatch(tostring(text or ""), "%S+") do
        local try = line == "" and word or (line .. " " .. word)
        if line ~= "" and textW(try, f) > w then
            table.insert(lines, line)
            line = word
        else
            line = try
        end
    end
    if line ~= "" then table.insert(lines, line) end
    return lines
end

-- ---------------------------------------------------------------- state

local function modeNames()
    local o = O()
    return (o and o.TIER_NAMES) or { "Potato", "Low", "Balanced", "High", "Ultra" }
end

local function pcInfo()
    local o = O()
    if not (o and o.pcInfo) then return nil end
    local ok, info = pcall(o.pcInfo)
    return ok and info or nil
end

local function currentMode()
    local o = O()
    local ok, t = pcall(function() return o and o.currentTier and o.currentTier() end)
    return ok and t or nil
end

local function isAuto()
    local a = api()
    return a ~= nil and a.setting and a.setting("perfAuto") == "1"
end

-- Rough video memory Cairn itself uses for a mode at this screen size (frame buffers, shadow
-- map, occlusion), in MB. Game art is shared with the game and not counted.
local MODE_MSAA   = { 2, 2, 4, 4, 8 }
local MODE_SHADOW = { 0, 0, 1024, 2048, 4096 }
local function vramEstimate(mode)
    local px = getCore():getScreenWidth() * getCore():getScreenHeight()
    local msaa, shadow = MODE_MSAA[mode] or 4, MODE_SHADOW[mode] or 0
    local bytes = px * (msaa * 8 + 8)                      -- multisampled colour + depth, resolved copy
    bytes = bytes + px * 8                                 -- temporal smoothing history
    bytes = bytes + shadow * shadow * 4                    -- sun shadow map
    if mode >= 3 then bytes = bytes + px * 4 end           -- ambient occlusion
    return math.floor(bytes / (1024 * 1024) + 0.5)
end

-- ---------------------------------------------------------------- what's new

-- Newest first. Shown in the panel's "What's new" tab, which opens by itself once after an update.
CairnMainMenu.NEWS = {
    { version = "1.46.1", title = "Doors that swing, the engine's roofs and no more coloured blocks", items = {
        "Doors swing: opening or shutting a door turns it on its hinges, quick off the latch and easing into the stop, instead of snapping between two pictures. The old door is never drawn twice while it moves.",
        "The Cairn360 engine's roofs: the game's low pitch, every slope wearing the building's own roof picture, with shingle rows, ridge and hip caps, valley flashing and brick chimneys (Graphics > Iso look).",
        "No more green or red blocks: a zombie, person or car the game itself hides (out of sight, in the fog, not loaded yet) is no longer drawn as a coloured box.",
        "Power lines no longer break into floating dashes when the view is turned.",
        "A new setup screen on the title screen, before you make a world: your PC (with a recommended mode), the look, the world switches and the controls.",
    } },
    { version = "1.46.0", title = "The Odin renderer: hordes, real roofs and a faster 3D world", items = {
        "Cairn's new native renderer (Odin, cairn_gl.dll) draws on the game's own OpenGL: the 3D world, far zombies, crowds and roofs. Windows; other systems keep the old drawing. Cairn menu > World > Cairn Odin renderer.",
        "Zombie hordes: up to 100,000 Odin zombies around you (World > Zombie horde), dressed in the game's own outfits, hair and hats, at almost no CPU cost; or spawn the game's real zombies in batches.",
        "Far zombies drawn by Odin with clothes, hair and hats, and they skip the game's skeleton animation: big hordes cost much less CPU. Near and hunting zombies keep the game's model, attacks and blood.",
        "Roofs rebuilt: pitched roofs to a ridge with bold roof tiles, a thin trim and gable ends, no gaps; flat shop roofs get a parapet and AC units. The game's roof pictures, one to one with iso, are a switch away.",
        "Reference: a new Look with clean warm daylight, crisp detail and long soft sun shadows.",
        "The 3D world is culled and drawn natively, about twice as fast. Experimental: rebuild only the chunks that changed, and light that follows day and night without rebuilds.",
        "Crash guard: if the game ever closes badly while the Odin renderer is on, Cairn switches it off next time and tells you.",
    } },
    { version = "1.45.1", title = "Vanilla roofs in 3D and the golden-hour iso look", items = {
        "Golden: a new Look (F7 > Look) with warm low sunlight, slightly faded colours and cool blue shade.",
        "Sun shadows in iso (F7 > Graphics > Iso look): soft sun shadows on the game's own look, redrawn only when the sun moves or the world rebuilds.",
        "Long low sun: the sun stays low all day, so shadows stay long.",
        "Contact shadows (baked): soft darkening where walls and fences meet the ground, worked out once when the world is built.",
        "Curbs: roads and car parks sit about 12 cm below the grass and sidewalks, with a concrete curb face along the edge.",
        "Switched on for you when your PC can carry them: contact shadows and curbs from Balanced mode, sun shadows from High. Long low sun stays your choice.",
        "Vanilla roofs in 3D (on by default): solid roofs with the game's low pitch and gable ends, wearing each building's own roof pictures; flat shop roofs stay flat with their vents. The Vanilla Roofs add-on is now built in.",
        "Roofs follow the game's roof plan: ridges, slopes, valleys and gable ends come from where the game's own roof tiles sit, so each house keeps its own roof shape.",
        "Skip the game's hidden 2D world (experimental, Performance tab > Frame rate boost): the game stops drawing its flat floors under the 3D view. The profiler card shows what the game's 2D world costs, so you can compare.",
        "The F7 > Graphics > Iso look section is regrouped (Light and shade, Roofs and streets) with a Pick for my PC button.",
        "Cars, props and people now have a sun side and a shade side, and a soft shadow under them, so they sit on the ground instead of looking pasted on.",
        "Roofs: flat roofs stay flat (a small sloped canopy no longer turns the whole roof into a pitched one), sloped roof faces are shaded by the sun, and shop awnings lie along the wall instead of sticking out like teeth.",
    } },
    { version = "1.44.0", title = "Isometric 3D, made lighter", items = {
        "Isometric 3D only, in the game's own look: every texture comes from the game, so mods that change grass, trees, walls or anything else show up as they are.",
        "Turn the view freely: hold the middle mouse button and drag, to any angle. Backspace puts it back.",
        "Smoother: the 3D world is built only as far as the camera sees, rebuilds far less while you run, and stands still as cheaply as the game itself.",
        "17 Looks (F7 > Look tab), from Storybook and Moonlit to Comic, Sepia, VHS and Dusk. ARF shader packs work in iso again without the white haze.",
        "Trees go see-through when you stand behind them, windows and door frames sit where they should, and outside walls keep the building's siding.",
        "New: Hills (F7 > World > Experiments), the ticket desk (Ctrl+F9) and a Support the creator button.",
    } },
    { version = "1.43.2", title = "Updated for Build 42.22", items = {
        "Updated for the latest Project Zomboid (Build 42.22).",
        "Games now start in Isometric 3D. F7 goes 3D iso, off - Overview is gone. Middle-click (or [ and ]) turns the iso view, Backspace resets it.",
        "Try Cairn360 with your other mods: model packs, texture packs, maps and more work together.",
    } },
    { version = "1.43.0", title = "Made for Overview and First person", items = {
        "Games now start in Overview 3D, and F7 goes Overview, First person, off. Auto tune is on for everyone.",
        "Orange outlines follow what you see instead of a box, and first-person swings go where you look.",
    } },
    { version = "1.42.0", title = "A lighter load on the processor", items = {
        "The 3D world no longer rebuilds all the time: only when something changes, or as you walk.",
        "The profiler now shows how long world building takes.",
    } },
    { version = "1.41.0", title = "Solid walls, right menus, a sharper Auto tune", items = {
        "Walls are twice as thick, and their open ends are closed, for no more gaps at corners.",
        "Right-click menus open at your pointer in a turned view. Auto tune no longer blurs the picture when the processor is the limit.",
    } },
    { version = "1.40.0", title = "NVIDIA DLSS", items = {
        "DLSS now upscales the 3D world on NVIDIA RTX cards: download its files and pick a mode in the Engine tab.",
        "An early version: moving zombies and cars may smear for now.",
    } },
    { version = "1.39.0", title = "Getting ready for DLSS", items = {
        "A DLSS section in the Engine tab, with its modes and a button that fetches NVIDIA's files.",
        "DLSS doesn't change the picture yet: this is the groundwork.",
    } },
    { version = "1.38.0", title = "Deferred lamps", items = {
        "Each lamp is now drawn on its own, with no limit of 32. Lamp shadows are an early experiment.",
        "Needs Full lighting. Both switch off in the Engine tab.",
    } },
    { version = "1.37.0", title = "Auto tune and fuller buildings", items = {
        "An experimental multi-frame upscaling mode, for the iso view too.",
        "Auto tune holds your frame rate by itself, and windows and doors gain fuller surrounds. See the Engine tab.",
    } },
    { version = "1.36.0", title = "A welcome, a profiler, and more upscaling", items = {
        "A short welcome the first time you play: your PC, the look and the keys.",
        "A graphics profiler, render scale presets and dynamic resolution, all in the Engine tab.",
    } },
    { version = "1.35.0", title = "A smoother game", items = {
        "Single player: containers fill over several frames, and far zombies update less often in the 3D views.",
        "First person no longer hides things with the game's view cone. All three switch off in the Engine tab.",
    } },
    { version = "1.34.0", title = "Real waves and upscaling", items = {
        "Water now moves with a wave simulation that follows the wind.",
        "Render scale in the Engine tab: draw fewer pixels and sharpen them back up for more frame rate.",
    } },
    { version = "1.33.0", title = "Clouds that move", items = {
        "Cloud shadows drift over the ground with the wind, in every 3D view.",
        "A moving cloud layer in the sky follows the weather. Both are in the Engine tab.",
    } },
    { version = "1.32.0", title = "Bounced light and glowing lamps", items = {
        "Shaded walls now pick up warm light from the ground and cool light from the sky.",
        "Lamps glow in the air at night. Both have sliders in the Engine tab.",
    } },
    { version = "1.31.0", title = "The distant world, live", items = {
        "The map's distant land, roads and buildings now show in Overview and First person, not only in photo mode.",
        "Ambient occlusion and sunlight in the air now work alongside it. Switch it in the Engine tab.",
    } },
    { version = "1.30.0", title = "A deeper 3D engine", items = {
        "New Engine tab in the Cairn menu: every lighting and surface control together, with the roadmap.",
        "Rebuilt ambient occlusion, rain puddles that mirror the world in the iso view, and a wide-view lens for first person.",
    } },
    { version = "1.29.0", title = "First person: sandbox controls and looting", items = {
        "Sandbox-style keys in first person: left click attacks, right click uses, Ctrl sprints, Shift sneaks, Space interacts, the wheel chooses.",
        "A new panel beside the crosshair lists items and actions for what you look at, with 3D outlines on what's in reach.",
        "Body effects are gone from the shader packs.",
    } },
    { version = "1.28.0", title = "Cairn360: a new menu, and Isometric 3D first", items = {
        "A redesigned Cairn menu: labels on the left, controls on the right, clearer type, and a view switch in the title bar.",
        "F7 is now Isometric 3D on / off. Overview 3D and a returning First person view are in the Experimental tab, off by default.",
    } },
    { version = "1.27.0", title = "Cairn3D: Isometric 3D and Overview 3D", items = {
        "F7: Isometric 3D, Overview 3D, off. Faster Sodium-style drawing, on by default.",
        "3D outlines on hovered things; solid roofs with matching gables and clean eaves.",
        "Liquid-glass menu, and 20 screen effects in the Experimental tab (all off).",
    } },
    { version = "1.26.0", title = "Steady, solid and complete", items = {
        "No more shimmer in the iso view, no fog of war. Every object without a model gets a shape carved from its own picture.",
        "Water over the game's own, flat roof pieces fixed, models load much faster, clicks hit what you point at in any turn.",
    } },
    { version = "1.25.0", title = "Weather, water and a new Look", items = {
        "Real water, rain and snow on roofs and streets, autumn leaves in the wind: every view, every turn.",
        "Look tab: bloom, sun shafts, tilt-shift, colour and one-click looks. A new menu with themes.",
    } },
    { version = "1.24.0", title = "3D roofs everywhere", items = {
        "Cairn's whole 3D roofs are back in the 3D iso view, the vanilla look too.",
        "They wear the game's own roof tiles and still disappear when you go inside.",
    } },
    { version = "1.23.0", title = "Roof add-ons", items = {
        "Add-on mods can now draw Cairn's roofs. The first is Cairn360 Vanilla Roofs: the game's own roofs - its roof art, slopes and gables - as real 3D, in the vanilla look too.",
        "Roofs still disappear when you go inside. World tab: Add-on roofs switches the add-on's roofs on or off.",
    } },
    { version = "1.22.0", title = "Models built in, shaders back", items = {
        "8,629 3D models (PZ Voxel Studio / Project Viewpoint) now come with Cairn: furniture, appliances, signs and more stand in 3D, in the vanilla look too.",
        "Shader packs are back: F8 cycles them, the Shaders tab tunes them. They start off; a pack you pick also runs over the vanilla look.",
        "If you installed the separate Cairn360 Models mod, turn it off: Cairn has them now.",
    } },
    { version = "1.21.0", title = "Vanilla look, real 3D models", items = {
        "Model packs from PZ Voxel Studio and Project Viewpoint (package.properties) load as they are, in mods or in Zomboid/cairn/modelpacks.",
        "Their models show in the vanilla look too: the game's art style with real 3D objects you can turn around.",
        "Shader packs, F8 and Cairn's old built-in furniture are gone; the mod is about 16 MB smaller.",
    } },
    { version = "1.20.0", title = "The game's own look", items = {
        "Vanilla look: the 3D iso view looks like the game itself - its sprites, its light and colours, a black void around the world.",
        "It stays that way when you turn the view ([ and ]) and in photo mode, so the game's art style goes everywhere you look.",
        "On by default for the iso view and photo mode; Home or Graphics > Look in the Cairn menu (hold F7) to change it.",
    } },
    { version = "1.19.0", title = "Solid, rounder, fuller", items = {
        "Fixed: since 1.17 some surfaces vanished or turned black (furniture sides, leaves, texture-pack floors). Everything draws whole again.",
        "Furniture near you has bevelled edges, round things are smooth, and walls have solid tops.",
        "Trees get full crowns in third person, overview and photo mode; objects without a model wear their art all round.",
        "3D world radius up to 80. FarSight moved to the Experimental tab; temporal smoothing removed.",
    } },
    { version = "1.18.0", title = "Play KnoxMap maps", items = {
        "The Maps tab finds every map made with KnoxMap (euclid80tr's real-place map maker): turn one on and pick it in New Game.",
        "Maps that need another mod (Erika's Tiles) switch it on too, or say it's missing.",
        "Big maps say when they need more memory, with one click to raise the game's limit.",
    } },
    { version = "1.17.0", title = "Lighter, faster, and a cleaner menu", items = {
        "The 3D world takes a third less video memory, and the game no longer keeps a second copy of it.",
        "Only what you can see is drawn, plain ceilings are merged, and the distant world keeps far less map data in memory.",
        "New Performance & memory page (hold F7): live memory use, the game's memory limit checked against your RAM, and one click for the recommended limit.",
        "The menu's tabs are grouped and Home has shortcuts to where things are.",
    } },
    { version = "1.16.0", title = "Custom maps", items = {
        "New Maps tab in the Cairn menu (hold F7, or Cairn menu on the title screen): Cairn's own custom maps folder, ready for the maps we make.",
        "Open the folder, make a new map from a template (map.info and spawnpoints.lua), and see each map's state (ready, or what it still needs).",
        "Tick 'Use custom maps in new games' on the main menu and your maps show in New Game's map list.",
    } },
    { version = "1.15.0", title = "A new Cairn menu, and an unlimited view", items = {
        "The Cairn menu (hold F7) has a sidebar and a search box that finds any setting in any tab. New tabs: Home, Graphics, World, Photo mode, Camera, Controls.",
        "Photo mode tab: start photo mode, Be there, how far you see, and FarSight's loaded area, with a memory estimate for each size.",
        "Unlimited view distance: the distant LOD world can now reach the whole map. Past 4096 tiles a very light far ring takes over (some tens of MB of video memory).",
        "FarSight gets an EXTREME 504 x 504 loaded area (experimental, needs a lot of RAM). The loaded area itself can't be unlimited: the whole map wouldn't fit in any PC's memory.",
    } },
    { version = "1.11.0", title = "The far world, and an Experimental tab", items = {
        "Fixed: the distant LOD world left a bare square wherever the camera was (you saw it flying in photo mode). It now leaves room only where the full-detail world really is.",
        "Overview is back in the F7 cycle (3D iso, overview, third person, off; a switch in the Cairn menu takes it out again).",
        "Photo mode can't fly under the ground any more.",
        "New Experimental tab (hold F7): detailed LOD ground with every tile's own colour, windows on distant buildings that light up at night, shiny rippling water, every tree in nearby woods, and a full-detail world that follows the photo camera. All off to start with.",
    } },
    { version = "1.10.0", title = "Weather, light and a free camera", items = {
        "Rain and snow fall in 3D (never indoors or under roofs), the ground gets wet with puddles that mirror the sky and lights, and snow settles on roofs.",
        "Flashlights and car headlights cast real beams at night; tail and brake lights glow red, police light bars flash.",
        "Photo mode (Ctrl+F7 or the Cairn menu): the game pauses, the UI hides, and a free camera orbits, zooms and flies for screenshots and video.",
        "Objects with no 3D model get a shape fitted to their own picture (a stool stays small, a post stays thin), for any sprite from any mod.",
        "Split screen: each controller player turns their own 3D iso view with a flick of the right stick (aim follows the turn).",
        "F7 is instant: the area around you appears at once, the rest fills in over a few frames.",
    } },
    { version = "1.9.1", title = "Quality of life", items = {
        "Start in 3D (optional): a save opens straight into the 3D view you used last.",
        "The view's name shows for a moment when you press F7.",
        "A card with Cairn's keys the first time you enter 3D (the Cairn menu shows it again).",
        "Optional FPS counter. Escape closes the Cairn menu.",
        "This panel comes back properly after you quit to the main menu.",
    } },
    { version = "1.9.0", title = "An isometric 3D engine", items = {
        "Cairn is now built around the 3D iso view. First person is gone; F7 goes 3D iso, third person, off.",
        "Split screen: plug in a controller while you play and press A on it. Player 2 joins with their own 3D iso view (players 3 and 4 too).",
        "Each player has their own camera, 3D world and renderer, so neither view slows or disturbs the other.",
        "A note tells you when a free controller can join.",
        "This What's new page.",
    } },
    { version = "1.8.0", title = "No shimmer, no flicker", items = {
        "Temporal smoothing: grass, leaves, fences and edges stay perfectly still.",
        "Floors, ceilings and walls never fight through each other; no more slits at wall seams.",
        "Steady distant textures, shadows and ambient occlusion.",
        "Scan System and Performance modes (Auto, Potato, Low, Balanced, High, Ultra) here on the main menu.",
        "Video memory is given back when the 3D view is off.",
    } },
}

-- ---------------------------------------------------------------- panel

function CairnMainMenu:new()
    local o = ISUIElement:new(0, 0, PW, 230)
    setmetatable(o, self)
    self.__index = self
    o.scanning = nil
    o.message = nil
    o.messageColor = C.dim
    o.dropOpen = false
    o.hits = {}
    o.shown = false
    o.tab = "setup"
    o.moveWithMouse = false
    return o
end

function CairnMainMenu:rect(x, y, w, h, c, a) self:drawRect(x, y, w, h, (a or 1) * c[4], c[1], c[2], c[3]) end
function CairnMainMenu:border(x, y, w, h, c) self:drawRectBorder(x, y, w, h, c[4], c[1], c[2], c[3]) end
function CairnMainMenu:text(s, x, y, c, f) self:drawText(s, x, y, c[1], c[2], c[3], c[4], f or FONT) end

function CairnMainMenu:hot(x, y, w, h)
    local mx, my = self:getMouseX(), self:getMouseY()
    return mx >= x and mx < x + w and my >= y and my < y + h
end

function CairnMainMenu:button(label, x, y, w, h, fn, primary, disabled)
    local hot = not disabled and not self.dropOpen and self:hot(x, y, w, h)
    local c = disabled and C.field or (hot and C.btnHot or (primary and C.accDim or C.button))
    self:rect(x, y, w, h, c)
    self:drawRect(x, y, w, 1, 0.12, 1, 1, 1)
    self:border(x, y, w, h, C.edge)
    local tc = disabled and C.faint or C.text
    self:drawTextCentre(label, x + w / 2, y + math.floor((h - fontH()) / 2), tc[1], tc[2], tc[3], tc[4], FONT)
    if not disabled then table.insert(self.hits, { x, y, w, h, fn }) end
end

-- (no closures here: 42.23 RC1 threw while creating one every frame, in LuaEventManager.reroute)
-- Is the title screen showing its own buttons (not in game, no sub-screen open)?
local function titleShowing()
    local ms = MainScreen and MainScreen.instance
    if not ms then return false end
    local ok, visible = pcall(ms.isVisible, ms)
    if not ok or not visible then return false end
    if ms.inGame then return false end
    local bp = ms.bottomPanel
    if bp then
        local ok2, v = pcall(bp.isVisible, bp)
        if ok2 and not v then return false end
    end
    return true
end

function CairnMainMenu:place()
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local want = titleShowing()
    self.shown = want
    if want then
        self:setX(sw - self.width - 24)
        self:setY(sh - self.height - 150)
    else
        self.dropOpen = false
        self:setX(-self.width - 4000)                     -- out of sight (and out of the mouse's way)
        self:setY(0)
    end
end

function CairnMainMenu:startScan()
    local a = api()
    if not a then return end
    self.scanning = now()
    self.message = nil
    pcall(function()
        if a.rescanPc then a.rescanPc() elseif a.probePc then a.probePc() end
    end)
end

function CairnMainMenu:finishScan()
    self.scanning = nil
    local info = pcInfo()
    local o = O()
    if not (info and o and o.applyTier) then
        self.message = "Couldn't read the graphics card. Cairn will try again when the game starts."
        self.messageColor = C.warn
        return
    end
    o.applyTier(info.tier, true)
    local a = api()
    if a then a.setSetting("perfAuto", "1") end
    self.message = "Scan done: " .. info.name .. " mode applied (recommended for this PC)."
    self.messageColor = C.good
end

function CairnMainMenu:pick(i)
    self.dropOpen = false
    local o = O()
    local a = api()
    if not (o and o.applyTier and a) then return end
    if i == 0 then
        local info = pcInfo()
        if info then
            o.applyTier(info.tier, true)
            a.setSetting("perfAuto", "1")
            self.message = "Auto: " .. info.name .. " mode (recommended for this PC)."
            self.messageColor = C.good
        else
            a.setSetting("perfAuto", "1")
            self:startScan()
        end
        return
    end
    o.applyTier(i, true)
    a.setSetting("perfAuto", "0")
    self.message = modeNames()[i] .. " mode applied."
    self.messageColor = C.good
end

-- Drawing goes through these so the panel can lay itself out first without drawing (its height
-- is known before the frame is drawn, so it never shows a frame at the wrong size).
function CairnMainMenu:drawRect(...) if not self.noDraw then ISUIElement.drawRect(self, ...) end end
function CairnMainMenu:drawRectBorder(...) if not self.noDraw then ISUIElement.drawRectBorder(self, ...) end end
function CairnMainMenu:drawText(...) if not self.noDraw then ISUIElement.drawText(self, ...) end end
function CairnMainMenu:drawTextCentre(...) if not self.noDraw then ISUIElement.drawTextCentre(self, ...) end end
function CairnMainMenu:drawTextureScaled(...) if not self.noDraw then ISUIElement.drawTextureScaled(self, ...) end end

function CairnMainMenu:prerender()
    syncTheme()
    if not titleShowing() then self:place() return end
    if self.scanning then
        local info = pcInfo()
        if info and now() - self.scanning >= SCAN_MIN_MS then self:finishScan()
        elseif now() - self.scanning > 12000 then
            self.scanning = nil
            self.message = "The graphics card didn't answer. Cairn will try again when the game starts."
            self.messageColor = C.warn
        end
    end
    -- lay out without drawing, size the panel, then place it
    self.noDraw = true
    local ok, h = pcall(self.paint, self)
    self.noDraw = false
    if ok and type(h) == "number" and math.abs(h - self.height) > 0.5 then self:setHeight(h) end
    self:place()
    if not self.shown then return end
    self:rect(0, 0, self.width, self.height, C.bg)
    self:border(0, 0, self.width, self.height, C.edge)
    self:rect(0, 0, 3, self.height, C.accent)
end

function CairnMainMenu:render()
    if not self.shown then return end
    self:paint()
end

-- Draws the panel (or, with noDraw, only measures it) and returns the height it needs.
function CairnMainMenu:paint()
    self.hits = {}
    local w = self.width
    local x, y = PAD + 4, PAD - 2
    local a = api()
    local o = O()

    -- title, with the Blender-rendered cairn emblem
    CairnArt = CairnArt or { bg = getTexture("media/textures/cairn/ui/cairn_panel_bg.png"), emblem = getTexture("media/textures/cairn/ui/cairn_emblem.png") }
    if CairnArt.emblem then
        local es = fontH(BIG) + 10
        self:drawTextureScaled(CairnArt.emblem, w - es - PAD, y - 4, es, es, 1, 1, 1, 1)
    end
    self:text("CAIRN360", x, y, C.accent, BIG)
    local tw = textW("CAIRN360", BIG)
    local ver = ""
    pcall(function() if a and a.version then ver = "  " .. tostring(a.version()) end end)
    self:text("PZ360 by AtomicHD" .. ver, x + tw + 10, y + fontH(BIG) - fontH() - 1, C.dim)
    y = y + fontH(BIG) + 6

    if not a then
        self:text("Cairn's 3D engine isn't loaded.", x, y, C.warn)
        y = y + fontH() + 2
        self:text("Enable ZombieBuddy and Cairn360 in Mods, then restart the game.", x, y, C.dim)
        return y + fontH() + PAD
    end

    -- tabs: Setup | What's new
    local tabs = { { "setup", "Setup" }, { "news", "What's new" } }
    local tx = x
    for _, t in ipairs(tabs) do
        local tw2 = textW(t[2]) + 20
        local on = self.tab == t[1]
        local hot = not on and not self.dropOpen and self:hot(tx, y, tw2, ROW - 2)
        self:rect(tx, y, tw2, ROW - 2, on and C.accDim or (hot and C.btnHot or C.button))
        if on then self:rect(tx, y + ROW - 4, tw2, 2, C.accent) end
        self:text(t[2], tx + 10, y + math.floor((ROW - 2 - fontH()) / 2), on and C.text or C.dim)
        local id = t[1]
        table.insert(self.hits, { tx, y, tw2, ROW - 2, function() self:setTab(id) end })
        tx = tx + tw2 + 6
    end
    y = y + ROW + 4
    if self.tab == "news" then return self:paintNews(x, y, w) end

    -- this PC
    local info = pcInfo()
    if self.scanning then
        local t = math.min(1, (now() - self.scanning) / SCAN_MIN_MS)
        self:text("Scanning graphics card, video memory, CPU and RAM...", x, y, C.text)
        y = y + fontH() + 4
        self:rect(x, y, w - x - PAD, 4, C.field)
        local k = (math.sin(now() / 160) + 1) / 2
        self:rect(x, y, (w - x - PAD) * math.max(t, 0.15 + 0.1 * k), 4, C.accent)
        y = y + 10
    elseif info then
        local gpu = (info.gpu or ""):gsub("/PCIe.*$", ""):gsub("/SSE2$", "")
        self:text(fit(gpu ~= "" and gpu or "Unknown graphics card", w - x - PAD), x, y, C.text)
        y = y + fontH() + 1
        local parts = {}
        if info.vram > 0 then table.insert(parts, math.floor(info.vram / 1024 + 0.5) .. " GB VRAM") end
        if info.threads > 0 then table.insert(parts, info.threads .. " CPU threads") end
        if info.ram > 0 then table.insert(parts, math.floor(info.ram / 1024 + 0.5) .. " GB RAM") end
        self:text(fit(table.concat(parts, "  |  "), w - x - PAD), x, y, C.dim)
        y = y + fontH() + 1
        local mc = MODE_COLORS[info.tier] or C.text
        self:text("Recommended:", x, y, C.faint)
        local rx = x + textW("Recommended:") + 6
        self:text(info.name, rx, y, mc)
        local tail = "  score " .. info.score .. "/100"
        if info.reason and info.reason ~= "" and info.reason ~= "from the graphics card" then tail = tail .. ", " .. info.reason end
        self:text(fit(tail, w - rx - textW(info.name) - PAD), rx + textW(info.name), y, C.faint)
        y = y + fontH() + 4
    else
        self:text("Scan this PC to pick a performance mode.", x, y, C.dim)
        y = y + fontH() + 1
        y = y + 3
    end

    -- buttons
    local bh = ROW
    local bw = math.floor((w - x - PAD - 8) / 2)
    self:button(self.scanning and "Scanning" or "Scan this PC", x, y, bw, bh, function() self:startScan() end, true, self.scanning ~= nil)
    self:button("Cairn menu", x + bw + 8, y, bw, bh, function()
        if ArfSettings and ArfSettings.toggle then
            local ok = pcall(ArfSettings.toggle)
            if not ok then self.message = "The Cairn menu opens in game (hold F7)." self.messageColor = C.warn end
        else
            self.message = "The Cairn menu opens in game (hold F7)."
            self.messageColor = C.warn
        end
    end, false, false)
    y = y + bh + 8
    -- support the creator: AtomicHD's YouTube channel
    self:button(CairnSupport and CairnSupport.LABEL or "Support the creator", x, y, w - x - PAD, bh, function()
        if CairnSupport and not CairnSupport.open() then
            self.message = "Link copied: " .. CairnSupport.URL
            self.messageColor = C.dim
        end
    end, false, false)
    y = y + bh + 8

    -- performance mode dropdown
    self:text("Performance mode", x, y + 4, C.dim)
    local lx = x + 128
    local dw = w - lx - PAD
    local cur = currentMode()
    local names = modeNames()
    local label
    if isAuto() and info then label = "Auto - " .. info.name
    elseif cur and names[cur] then label = names[cur]
    else label = "Not set (Auto when you play)" end
    local hot = not self.dropOpen and self:hot(lx, y, dw, bh)
    self:rect(lx, y, dw, bh, hot and C.btnHot or C.field)
    self:border(lx, y, dw, bh, self.dropOpen and C.accent or C.edge)
    local lc = (cur and MODE_COLORS[cur]) or C.text
    self:text(fit(label, dw - 28), lx + 8, y + math.floor((bh - fontH()) / 2), lc)
    -- arrow
    for i = 0, 3 do self:drawRect(lx + dw - 16 + i, y + 10 + i, 8 - i * 2, 1, 1, C.dim[1], C.dim[2], C.dim[3]) end
    table.insert(self.hits, { lx, y, dw, bh, function() self.dropOpen = not self.dropOpen end })
    local dropY = y + bh
    y = y + bh + 6

    -- what the mode does
    local m = cur
    if m and o and o.TIER_DESCS and o.TIER_DESCS[m] then
        local desc = o.TIER_DESCS[m]
        -- two lines at most
        local words, line, lines = {}, "", {}
        for wd in string.gmatch(desc, "%S+") do table.insert(words, wd) end
        for _, wd in ipairs(words) do
            local try = line == "" and wd or (line .. " " .. wd)
            if textW(try) > w - x - PAD then table.insert(lines, line) line = wd else line = try end
        end
        if line ~= "" then table.insert(lines, line) end
        for i = 1, math.min(3, #lines) do
            self:text(lines[i], x, y, C.faint)
            y = y + fontH()
        end
        self:text("Cairn's video memory: about " .. vramEstimate(m) .. " MB at this screen size", x, y, C.faint)
        y = y + fontH() + 2
    end

    if self.message then
        self:text(fit(self.message, w - x - PAD), x, y, self.messageColor or C.dim)
        y = y + fontH() + 2
    end

    -- the open dropdown lists the modes under the box; the panel grows to hold it
    local items = { "Auto (recommended for this PC)" }
    for _, n in ipairs(names) do table.insert(items, n) end
    local total = #items * ROW
    local want = y + PAD - 2
    if self.dropOpen then want = math.max(want, dropY + total + PAD) end

    if self.dropOpen then
        local top = dropY
        self:rect(lx - 1, top - 1, dw + 2, total + 2, C.bg, 1.1)
        self:rect(lx, top, dw, total, C.field)
        self:border(lx - 1, top - 1, dw + 2, total + 2, C.accDim)
        local mx, my = self:getMouseX(), self:getMouseY()
        self.hits = {}
        for k, it in ipairs(items) do
            local iy = top + (k - 1) * ROW
            local h2 = mx >= lx and mx < lx + dw and my >= iy and my < iy + ROW
            local sel = (k == 1 and isAuto()) or (k > 1 and not isAuto() and cur == k - 1)
            if h2 or sel then self:rect(lx + 1, iy, dw - 2, ROW, h2 and C.btnHot or C.accDim, h2 and 0.95 or 0.5) end
            local tc = k == 1 and C.accent or (MODE_COLORS[k - 1] or C.text)
            local rec = (k > 1 and info and info.tier == k - 1) and "  (recommended)" or ""
            self:text(fit(it .. rec, dw - 14), lx + 8, iy + math.floor((ROW - fontH()) / 2), tc)
            local pickIndex = k - 1
            table.insert(self.hits, { lx, iy, dw, ROW, function() self:pick(pickIndex) end })
        end
        table.insert(self.hits, { 0, 0, self.width, self.height, function() self.dropOpen = false end })
    end
    return want
end

function CairnMainMenu:setTab(id)
    self.tab = id
    self.dropOpen = false
    self.message = nil
    local a = api()
    if a and id == "news" then pcall(function() a.setSetting("newsSeen", tostring(a.version())) end) end
end

-- The changelog; returns the height the panel needs.
function CairnMainMenu:paintNews(x, y, w)
    local width = w - x - PAD
    for n, entry in ipairs(CairnMainMenu.NEWS) do
        if n > 1 then
            self:rect(x, y, width, 1, C.edge)
            y = y + 4
        end
        if n == 1 then
            -- the newest update: a card with the Blender diorama (blender/menu/diorama.py) on top,
            -- the version as a copper badge over it, and numbered points below
            if CairnMainMenu.newsArt == nil then CairnMainMenu.newsArt = getTexture("media/textures/cairn/ui/shot_news.png") or getTexture("media/textures/cairn/ui/news_banner.png") or false end
            local bh = math.floor((width + 12) * 0.3)
            local cardH = bh + fontH(BIG) + 16
            for _, item in ipairs(entry.items) do cardH = cardH + #wrap(item, width - 26) * fontH() + 4 end
            self:rect(x - 6, y - 4, width + 12, cardH, C.edge, 0.35)
            if CairnMainMenu.newsArt then
                self:drawTextureScaled(CairnMainMenu.newsArt, x - 6, y - 4, width + 12, bh, 1, 1, 1, 1)
                for i = 0, 7 do self:drawRect(x - 6, y - 4 + bh - (i + 1) * 6, width + 12, 6, 0.09 * (8 - i), 0.03, 0.03, 0.04) end
            end
            self:rect(x - 6, y - 4, 3, cardH, C.accent)
            local badge = entry.version
            local bw = textW(badge) + 18
            self:rect(x + 4, y + 4, bw, fontH() + 6, C.bg)
            self:text(badge, x + 13, y + 7, C.accent)
            self:text(entry.title, x + 4, y - 4 + bh - fontH(BIG) - 8, C.text, BIG)
            y = y - 4 + bh + 10
            for k, item in ipairs(entry.items) do
                local lines = wrap(item, width - 26)
                self:rect(x, y + 1, 16, fontH() - 2, C.accDim)
                self:text(tostring(k), x + 4, y, C.text)
                for i, line in ipairs(lines) do
                    self:text(line, x + 24, y, C.text)
                    y = y + fontH()
                end
                y = y + 4
            end
            y = y + 4
            -- straight to the settings these points are about
            self:button("Open the Cairn menu", x, y, width, ROW, function()
                if ArfSettings and ArfSettings.toggle then pcall(ArfSettings.toggle) end
            end, false, false)
            y = y + ROW + 8
        else
        self:text(entry.version, x, y, C.dim, FONT)
        local vw = textW(entry.version, FONT)
        local th = fontH()
        self:text(fit(entry.title, width - vw - 12), x + vw + 10, y + th - fontH() - 1, C.dim)
        y = y + th + 4
        end
        -- older updates as one line each (the README has them all)
        for _, item in ipairs({}) do
            local lines = wrap(item, width - 14)
            for i, line in ipairs(lines) do
                if i == 1 then self:rect(x + 2, y + math.floor(fontH() / 2) - 1, 4, 4, n == 1 and C.accent or C.faint) end
                self:text(line, x + 14, y, n == 1 and C.text or C.faint)
                y = y + fontH()
            end
            y = y + 2
        end
        y = y + (n == 1 and 4 or 1)
    end
    return y + PAD - 6
end

function CairnMainMenu:onMouseDown(x, y)
    if not self.shown then return false end
    for _, hit in ipairs(self.hits or {}) do
        if x >= hit[1] and x < hit[1] + hit[3] and y >= hit[2] and y < hit[2] + hit[4] then
            local ok, err = pcall(hit[5])
            if not ok then
                self.message = "That didn't work: " .. tostring(err)
                self.messageColor = C.warn
            end
            return true
        end
    end
    self.dropOpen = false
    return true
end

function CairnMainMenu:onMouseUp() return self.shown end
function CairnMainMenu:onMouseWheel() return self.shown end

-- ---------------------------------------------------------------- create on the title screen

function CairnMainMenu.ensure()
    if CairnMainMenu.instance then return CairnMainMenu.instance end
    local ok, err = pcall(function()
        local p = CairnMainMenu:new()
        p:initialise()
        p:addToUIManager()
        p:setAlwaysOnTop(true)
        CairnMainMenu.instance = p
    end)
    if not ok then print("[Cairn] main menu panel failed: " .. tostring(err)) end
    return CairnMainMenu.instance
end

Events.OnMainMenuEnter.Add(function()
    -- back from a game: Cairn lets go of the old world (its map, rooms and 3D data) before the next one loads
    pcall(function() if CairnAPI and CairnAPI.leftGame then CairnAPI.leftGame() end end)
    -- a fresh panel each time (the game clears its UI between the menu and a game)
    if CairnMainMenu.instance then
        pcall(function() CairnMainMenu.instance:removeFromUIManager() end)
        CairnMainMenu.instance = nil
    end
    local p = CairnMainMenu.ensure()
    -- first visit after an update: open on What's new (once)
    pcall(function()
        local a = api()
    end)
    -- read the PC in the background so the panel can show it straight away
    local a = api()
    if a and a.probePc then pcall(a.probePc) end
    -- start reading the 3D model packs now, so the props are in place when the game starts
    if a and a.preloadPacks then pcall(a.preloadPacks) end
end)
if MainScreen and MainScreen.instance and not MainScreen.instance.inGame then CairnMainMenu.ensure() end
