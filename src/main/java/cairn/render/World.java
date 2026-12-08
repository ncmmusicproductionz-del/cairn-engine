package cairn.render;

import java.util.Properties;
import java.util.Random;

/** The calendar, the weather, how warm you are, and when the power and water go. Cairn's own rules. */
final class World {
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
    private static final int[] DAYS = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    private static final float[] HIGHS = {5f, 7f, 12f, 18f, 23f, 28f, 31f, 30f, 26f, 20f, 12f, 6f};    // a Kentucky year, Celsius

    int startMonth = 6, startDay = 9;
    int powerOffDay = 14, waterOffDay = 14;       // 0 means never
    float wet, bodyTemp = 37f, weatherLeft = 6f;

    /** Month and day, counted from the day you started. */
    int[] date(int dayNumber) {
        int m = startMonth, d = startDay + dayNumber - 1;
        while (d > DAYS[m]) { d -= DAYS[m]; m = (m + 1) % 12; }
        return new int[]{m, d};
    }
    String dateText(int dayNumber) { int[] a = date(dayNumber); return MONTHS[a[0]] + " " + a[1]; }

    float airTemp(int dayNumber, float hour, int weather) {
        int[] a = date(dayNumber);
        int next = (a[0] + 1) % 12;
        float f = a[1] / (float) DAYS[a[0]];
        float high = HIGHS[a[0]] + (HIGHS[next] - HIGHS[a[0]]) * f * 0.5f;
        float swing = (float) Math.cos((hour - 15f) / 24f * Math.PI * 2);       // warmest mid-afternoon
        return high - 7f + 7f * swing - weather * 2f;
    }

    boolean powerOn(int dayNumber) { return powerOffDay == 0 || dayNumber < powerOffDay; }
    boolean waterOn(int dayNumber) { return waterOffDay == 0 || dayNumber < waterOffDay; }

    /** Moves on: returns the new weather (0 clear, 1 rain, 2 heavy rain). */
    int nextWeather(float hours, int weather, Random r) {
        weatherLeft -= hours;
        if (weatherLeft > 0f) return weather;
        float k = r.nextFloat();
        int w = k < 0.65f ? 0 : k < 0.9f ? 1 : 2;
        weatherLeft = w == 0 ? 6f + r.nextFloat() * 18f : 2f + r.nextFloat() * 6f;
        return w;
    }

    /** Warmth and wetness. Returns the change to health. */
    float update(float hours, float air, float insulation, boolean inside, boolean raining, boolean moving, boolean running, boolean asleep, float coldFactor) {
        if (raining && !inside) wet = Math.min(1f, wet + 0.7f * hours);
        else wet = Math.max(0f, wet - (inside ? 0.25f : 0.15f) * hours);
        float feels = air + (inside ? 5f : 0f) + insulation * 22f - wet * 9f + (running ? 7f : moving ? 3f : asleep ? -2f : 0f);
        // comfortable around 18 to 26: outside that, the body drifts slowly
        float aim = feels < 18f ? 37f - (18f - feels) * 0.16f * coldFactor : feels > 26f ? 37f + (feels - 26f) * 0.12f : 37f;
        aim = Math.max(32f, Math.min(41.5f, aim));
        bodyTemp += (aim - bodyTemp) * Math.min(1f, hours * 0.9f);
        float h = 0f;
        if (coldLevel() >= 4) h -= 9f * hours;
        if (hotLevel() >= 4) h -= 7f * hours;
        return h;
    }
    int coldLevel() { return bodyTemp < 33.5f ? 4 : bodyTemp < 34.5f ? 3 : bodyTemp < 35.5f ? 2 : bodyTemp < 36.3f ? 1 : 0; }
    int hotLevel() { return bodyTemp > 40f ? 4 : bodyTemp > 39.2f ? 3 : bodyTemp > 38.4f ? 2 : bodyTemp > 37.7f ? 1 : 0; }
    int wetLevel() { return wet > 0.75f ? 4 : wet > 0.5f ? 3 : wet > 0.25f ? 2 : wet > 0.05f ? 1 : 0; }

    void reset(int month, int day, int power, int water) {
        startMonth = month; startDay = day; powerOffDay = power; waterOffDay = water;
        wet = 0f; bodyTemp = 37f; weatherLeft = 6f;
    }

    void save(Properties p) {
        p.setProperty("world", startMonth + "," + startDay + "," + powerOffDay + "," + waterOffDay + "," + wet + "," + bodyTemp + "," + weatherLeft);
    }
    void load(Properties p) {
        String[] a = p.getProperty("world", "6,9,14,14,0,37,6").split(",");
        startMonth = Integer.parseInt(a[0]); startDay = Integer.parseInt(a[1]); powerOffDay = Integer.parseInt(a[2]); waterOffDay = Integer.parseInt(a[3]);
        wet = Float.parseFloat(a[4]); bodyTemp = Float.parseFloat(a[5]); weatherLeft = Float.parseFloat(a[6]);
    }
}
