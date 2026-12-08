-- Cairn360 by AtomicHD - https://www.youtube.com/atomichd
-- Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
-- "Support the creator": opens AtomicHD's YouTube channel in the web browser (Steam overlay or the
-- system browser, whichever the game uses). If the game can't open links, the address is copied.
CairnSupport = CairnSupport or {}
CairnSupport.URL = "https://www.youtube.com/@atomicHD"
CairnSupport.LABEL = "Support the creator  -  YouTube @AtomicHD"

function CairnSupport.open()
    local url = CairnSupport.URL
    local ok = false
    if openUrl then ok = pcall(openUrl, url) end
    if not ok and Clipboard and Clipboard.setClipboard then
        pcall(Clipboard.setClipboard, url)
        local p = getPlayer and getPlayer()
        if p then pcall(function() HaloTextHelper.addText(p, "Link copied: " .. url) end) end
    end
    return ok
end
