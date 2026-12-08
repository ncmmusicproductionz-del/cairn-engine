-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
-- In a turned view the game's cursor is moved so clicks pick what's under the pointer; the
-- right-click menu would open there too. This puts it back at the real pointer.
local function wrap()
    local W = ISWorldObjectContextMenu
    if not W or W.cairnTurnedMenu then return end
    W.cairnTurnedMenu = true
    local create = W.createMenu
    W.createMenu = function(...)
        local menu = create(...)
        local a = CairnAPI
        if type(menu) == "table" and a and a.realMouseX and menu.setX then
            local x, y = a.realMouseX(), a.realMouseY()
            if x >= 0 then
                local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
                menu:setX(math.max(0, math.min(x, sw - menu:getWidth())))
                menu:setY(math.max(0, math.min(y, sh - menu:getHeight())))
            end
        end
        return menu
    end
end
Events.OnGameStart.Add(wrap)
