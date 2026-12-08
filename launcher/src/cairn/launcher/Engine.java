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
        List<String> cp = new ArrayList<>(List.of(
                shots.resolve("classes").toString(),
                home.resolve("out/gltest").toString(),
                mod.resolve("source/src/gltest/resources").toString(),
                home.resolve("out/jar").toString(),
                home.resolve("out/mod").toString(),
                game.resolve("projectzomboid.jar").toString()));
        if (Files.isRegularFile(game.resolve("ZombieBuddy.jar"))) cp.add(game.resolve("ZombieBuddy.jar").toString());
        int cpus = Runtime.getRuntime().availableProcessors();
        List<String> c = new ArrayList<>(List.of(
                java.toString(),
                "-Djava.library.path=" + game.resolve("win64") + File.pathSeparator + game,
                "-Duser.home=" + shots.resolve("areahome"),
                "-Dcairn.realHome=" + userZomboid,
                "-Dcairn.gameMedia=" + game.resolve("media"),
                "-Dcairn.saves=" + home.resolve("editor/saves"),
                "-Xmx" + memoryGB + "g",
                "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=10", "-XX:+ParallelRefProcEnabled", "-XX:ParallelGCThreads=" + cpus));
        c.addAll(extra);
        c.addAll(List.of(
                "-cp", String.join(File.pathSeparator, cp),
                "cairn.render.TestArea",
                mod.resolve("42").toString(),
                mod.resolve("source/examples/DemoMod").toString()));
        return c;
    }
}
