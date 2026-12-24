package net.blixercz.blocksong.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A dedicated server in a process of its own, as players run it: no client classes, reached over the network.
 * The build prepares its folder and the command that starts it, see {@code gametest-server.gradle}.
 */
final class TestServer implements AutoCloseable {
    /** Where the server lists the classes it has loaded. */
    private static final String CLASSES = "classes.log";

    final String address;
    private final String name;
    private final Path directory;
    private final Process process;
    private final PrintWriter console;
    private final List<String> output = new ArrayList<>(); // guarded by itself

    /** Starts the server in the background, see {@link #isReady}. */
    TestServer(boolean withBlockSong) throws IOException {
        name = withBlockSong ? "with" : "without";
        Path launchFile = Path.of(System.getProperty("blocksong.gametest.server"));
        directory = launchFile.resolveSibling(name);
        JsonObject launch = JsonParser.parseString(Files.readString(launchFile)).getAsJsonObject();
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        address = "127.0.0.1:" + port;
        Path classpath = directory.resolve("classpath.txt");
        Files.writeString(classpath, "-cp \"" + launch.get("classpath").getAsString().replace("\\", "\\\\") + "\"");

        List<String> command = new ArrayList<>();
        command.add(launch.get("java").getAsString());
        command.add("-Xmx1G");
        command.add("-Xlog:class+load:file=" + CLASSES);
        if (!withBlockSong) {
            command.add("-Dfabric.debug.disableModIds=blocksong"); // elsewhere the folder just doesn't have it
        }
        for (JsonElement arg : launch.getAsJsonArray("jvmArgs")) {
            command.add(arg.getAsString());
        }
        command.add("@" + classpath);
        command.add(launch.get("main").getAsString());
        for (JsonElement arg : launch.getAsJsonArray("args")) {
            command.add(arg.getAsString());
        }
        if (!command.contains("nogui")) {
            command.add("nogui");
        }
        command.add("--port");
        command.add(String.valueOf(port));
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
        launch.getAsJsonObject("environment").entrySet().forEach(e -> builder.environment().put(e.getKey(), e.getValue().getAsString()));
        process = builder.start();
        console = new PrintWriter(process.outputWriter(), true);
        Thread reader = new Thread(this::readOutput, "Test server " + name);
        reader.setDaemon(true);
        reader.start();
    }

    private void readOutput() {
        try (BufferedReader reader = process.inputReader()) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                synchronized (output) {
                    output.add(line);
                }
            }
        } catch (IOException e) {
            // the server has ended
        }
    }

    /** True once players can connect. */
    boolean isReady() {
        return find(0, Pattern.compile("Done \\(")) != null;
    }

    boolean isAlive() {
        return process.isAlive();
    }

    /** Runs a console command and returns the position in the output for {@link #find}. */
    int run(String command) {
        int position;
        synchronized (output) {
            position = output.size();
        }
        console.println(command);
        return position;
    }

    /** The first match in the output from the position on, or null. */
    Matcher find(int position, Pattern pattern) {
        synchronized (output) {
            for (int i = position; i < output.size(); i++) {
                Matcher matcher = pattern.matcher(output.get(i));
                if (matcher.find()) {
                    return matcher;
                }
            }
        }
        return null;
    }

    /** The last lines of the output, for error messages. */
    String tail() {
        synchronized (output) {
            return String.join("\n", output.subList(Math.max(0, output.size() - 40), output.size()));
        }
    }

    /** BlockSong's classes the server has loaded, without those of the test itself. */
    List<String> blockSongClasses() throws IOException {
        Pattern pattern = Pattern.compile("\\snet\\.blixercz\\.blocksong\\.([\\w.$]+)");
        try (var lines = Files.lines(directory.resolve(CLASSES))) {
            return lines.map(pattern::matcher).filter(Matcher::find).map(m -> m.group(1))
                    .filter(c -> !c.startsWith("gametest") && !c.contains("$$Lambda")).distinct().sorted().toList();
        }
    }

    @Override
    public void close() {
        try {
            run("stop");
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                System.out.println("[BlockSong test] the server doesn't stop, ending it");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            process.destroyForcibly();
        }
    }
}
