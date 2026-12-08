package cairn.launcher;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The command that starts the Cairn360 engine: the same one Start_TestArea.bat runs, built without a batch file. */
final class Engine {
    private Engine() {}

    static List<String> command(Path home, Path game, int memoryGB) { return command(home, game, memoryGB, List.of()); }

    /** The same, with extra -D settings for a style of play (Viewpoint style). */
    static List<String> command(Path home, Path game, int memoryGB, List<String> extra) {
        Path shots = home.resolve("editor/shots"), mod = Paths.cairnMod(home);
        Path java = home.resolve("jdk/bin/javaw.exe");
        if (!Files.isRegularFile(java)) java = home.resolve("jdk/bin/java.exe");
        String userZomboid = Path.of(System.getProperty("user.home"), "Zomboid").toString();
        boolean repo = Paths.isRepo(home);
        List<String> cp = repo ? new ArrayList<>(List.of(
                home.resolve("out/classes").toString(),
                home.resolve("src/main/resources").toString(),
                home.resolve("src/gltest/resources").toString(),
                game.resolve("projectzomboid.jar").toString())) : new ArrayList<>(List.of(
                shots.resolve("classes").toString(),
                home.resolve("out/gltest").toString(),
                mod.resolve("source/src/gltest/resources").toString(),
                home.resolve("out/jar").toString(),
                home.resolve("out/mod").toString(),
                game.resolve("projectzomboid.jar").toString()));
        if (repo) for (String j : new String[]{"lib/lwjgl-vulkan-3.3.4.jar", "lib/cairn-arf.jar"}) if (Files.isRegularFile(home.resolve(j))) cp.add(home.resolve(j).toString());
        if (Files.isRegularFile(game.resolve("ZombieBuddy.jar"))) cp.add(game.resolve("ZombieBuddy.jar").toString());
        int cpus = Runtime.getRuntime().availableProcessors();
        List<String> c = new ArrayList<>(List.of(
                java.toString(),
                "-Djava.library.path=" + game.resolve("win64") + File.pathSeparator + game,
                "-Duser.home=" + (repo ? home.resolve("out/home") : shots.resolve("areahome")),
                "-Dcairn.realHome=" + userZomboid,
                "-Dcairn.gameMedia=" + game.resolve("media"),
                "-Dcairn.saves=" + home.resolve(repo ? "saves" : "editor/saves"),
                "-Xmx" + memoryGB + "g",
                "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=10", "-XX:+ParallelRefProcEnabled", "-XX:ParallelGCThreads=" + cpus));
        c.addAll(extra);
        c.addAll(List.of(
                "-cp", String.join(File.pathSeparator, cp),
                "cairn.render.TestArea",
                mod.resolve("42").toString(),
                (repo ? home.resolve("mod/examples/DemoMod") : mod.resolve("source/examples/DemoMod")).toString()));
        return c;
    }
}
