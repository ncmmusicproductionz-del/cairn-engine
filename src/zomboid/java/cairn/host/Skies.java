/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.util.List;

/**
 * Picks one of AtomicHD's skyboxes for the current weather and time of day.
 * Setting "skybox": "auto" (default), "off", or a skybox name such as "storm".
 */
public final class Skies {

    public static final List<String> NAMES = List.of(
            "clear", "cirrus", "cumulus", "mackerel", "hazy_summer", "overcast", "fog", "rain", "storm",
            "dawn", "golden_hour", "sunset", "purple_dusk", "apocalypse");

    private Skies() {}

    /**
     * @param hour   time of day 0..24
     * @param clouds cloud intensity 0..1
     * @param rain   rain intensity 0..1
     * @param fog    fog intensity 0..1
     * @param thunder true while a thunderstorm is active
     * @return skybox name (file media/cairn/sky/skybox_NAME.png) or null for none
     */
    public static String pick(float hour, float clouds, float rain, float snow, float fog, boolean thunder) {
        String set = CairnSettings.get("skybox", "auto");
        if (set.equalsIgnoreCase("off")) return null;
        if (!set.equalsIgnoreCase("auto") && NAMES.contains(set)) return set;
        if (thunder || rain > 0.6f) return "storm";
        if (rain > 0.12f || snow > 0.12f) return "rain";
        if (fog > 0.45f) return "fog";
        if (clouds > 0.7f) return "overcast";
        // clear-ish weather: the time of day decides
        if (hour >= 5f && hour < 7f) return "dawn";
        if (hour >= 17f && hour < 18.5f) return "golden_hour";
        if (hour >= 18.5f && hour < 20f) return "sunset";
        if (hour >= 20f && hour < 21.5f) return "purple_dusk";
        if (clouds > 0.45f) return "cumulus";
        if (clouds > 0.25f) return "mackerel";
        if (clouds > 0.1f) return "cirrus";
        return "clear";
    }
}
