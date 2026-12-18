package fr.uga.pddl4j.examples.sat;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs HSP and the SAT planner on the PDDL4J benchmark instances.
 *
 * Usage:
 *   java -cp "classes:lib/*" fr.uga.pddl4j.examples.sat.Benchmarks
 *        benchmarks Results_benchmark 1800
 *
 * The runtime is wall-clock time of a fresh JVM process (including JVM startup,
 * parsing, grounding and search) for BOTH planners. SAT plan validation is
 * disabled so that VAL does not distort the runtime comparison.
 */
public final class Benchmarks {

    private static final List<String> DOMAINS =
        Arrays.asList("blocksworld", "depots", "gripper", "logistics");

    private static final String HSP_CLASS =
        "fr.uga.pddl4j.planners.statespace.HSP";
    private static final String SAT_CLASS =
        "fr.uga.pddl4j.examples.sat.SAT";

    private static final Pattern PLAN_ACTION =
        Pattern.compile("(?m)^\\s*\\d+\\s*:\\s*\\(");

    private Benchmarks() {
    }

        private static final class Result {
        final String domain;
        final String problem;
        double hspSeconds = Double.NaN;
        double satSeconds = Double.NaN;
        int hspLength = -1;
        int satLength = -1;
        String hspStatus = "NOT_RUN";
        String satStatus = "NOT_RUN";

        Result(String domain, String problem) {
            this.domain = domain;
            this.problem = problem;
        }
    }

    private static final class Run {
        final double seconds;
        final int planLength;
        final String status;

        Run(double seconds, int planLength, String status) {
            this.seconds = seconds;
            this.planLength = planLength;
            this.status = status;
        }
    }

    public static void main(String[] args) throws Exception {
        Path benchmarkRoot = Paths.get(args.length > 0 ? args[0] : "benchmarks");
        Path outputRoot = Paths.get(args.length > 1 ? args[1] : "Results_benchmark");
        long timeoutSeconds = args.length > 2 ? Long.parseLong(args[2]) : 1800L;

        if (!Files.isDirectory(benchmarkRoot)) {
            throw new IllegalArgumentException(
                "Benchmark directory not found: " + benchmarkRoot.toAbsolutePath());
        }
        Files.createDirectories(outputRoot);

        for (String domain : DOMAINS) {
            Path domainDirectory = benchmarkRoot.resolve(domain);
            Path domainFile = domainDirectory.resolve("domain.pddl");

            if (!Files.isRegularFile(domainFile)) {
                System.err.println("Skipping " + domain
                    + ": missing " + domainFile);
                continue;
            }

            List<Path> problems;
            try (Stream<Path> files = Files.list(domainDirectory)) {
                problems = files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".pddl"))
                    .filter(p -> !p.getFileName().toString().equalsIgnoreCase("domain.pddl"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .collect(Collectors.toList());
            }


                        if (problems.isEmpty()) {
                System.err.println("No problem files found in " + domainDirectory);
                continue;
            }

            System.out.println("\n=== " + domain + " (" + problems.size() + " problems) ===");
            List<Result> results = new ArrayList<>();

            for (Path problemFile : problems) {
                Result result = new Result(domain, problemFile.getFileName().toString());
                System.out.println("\nProblem: " + result.problem);

                Run hsp = runPlanner(HSP_CLASS, domainFile, problemFile,
                    timeoutSeconds, false, outputRoot.resolve(domain + "_" + result.problem + "_hsp.log"));
                result.hspSeconds = hsp.seconds;
                result.hspLength = hsp.planLength;
                result.hspStatus = hsp.status;
                System.out.printf(Locale.ROOT, "HSP: %s, %.3f s, plan length=%d%n",
                    hsp.status, hsp.seconds, hsp.planLength);

                Run sat = runPlanner(SAT_CLASS, domainFile, problemFile,
                    timeoutSeconds, true, outputRoot.resolve(domain + "_" + result.problem + "_sat.log"));
                result.satSeconds = sat.seconds;
                result.satLength = sat.planLength;
                result.satStatus = sat.status;
                System.out.printf(Locale.ROOT, "SAT: %s, %.3f s, plan length=%d%n",
                    sat.status, sat.seconds, sat.planLength);

                results.add(result);
            }
                    // The assignment asks for problems ordered from easiest to hardest for HSP.
            results.sort(Comparator.comparingDouble(
                r -> Double.isNaN(r.hspSeconds) ? Double.POSITIVE_INFINITY : r.hspSeconds));

            writeCsv(outputRoot.resolve(domain + ".csv"), results);
            writeChart(outputRoot.resolve(domain + "_runtime.svg"), domain,
                "Total runtime (seconds)", results, true);
            writeChart(outputRoot.resolve(domain + "_makespan.svg"), domain,
                "Plan length (number of actions)", results, false);
        }

        System.out.println("\nFinished. CSV files and 8 SVG figures are in "
            + outputRoot.toAbsolutePath());
    }

    /**
     * Executes one planner in a separate JVM. This makes the measurement method
     * identical for HSP and SAT and avoids reusing planner state between instances.
     */
    private static Run runPlanner(String plannerClass, Path domain, Path problem,
                                  long timeoutSeconds, boolean sat, Path logFile)
        throws IOException {

        String java = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("java.class.path");

        List<String> command = new ArrayList<>(Arrays.asList(
            java, "-cp", classpath, plannerClass,
            domain.toString(), problem.toString(),
            "-t", Long.toString(timeoutSeconds)));

        if (sat) {
            command.add("--no-validation");
        } else {
            // PDDL4J HSP's default heuristic; set explicitly for reproducibility.
            command.add("-e");
            command.add("FAST_FORWARD");
        }

                Process process = new ProcessBuilder(command)
            .redirectErrorStream(true)
            .redirectOutput(logFile.toFile())
            .start();

        long start = System.nanoTime();
        boolean finished;
        try {
            finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return new Run(elapsedSeconds(start), -1, "INTERRUPTED");
        }

        double seconds = elapsedSeconds(start);
        if (!finished) {
            process.destroyForcibly();
            try {
                process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Run(seconds, -1, "TIMEOUT");
        }

        String output = Files.exists(logFile)
            ? Files.readString(logFile, StandardCharsets.UTF_8) : "";
        int planLength = countPlanActions(output);
        String status = process.exitValue() == 0 && planLength >= 0
            ? "SOLVED" : "FAILED";

        return new Run(seconds, planLength, status);
    }

        private static double elapsedSeconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000_000.0;
    }

    /**
     * Both PDDL4J planners print plans as numbered lines, e.g. "00: (move ...)".
     * If no numbered plan is present, return -1 rather than treating failure as
     * a zero-action plan.
     */
    private static int countPlanActions(String output) {
        Matcher matcher = PLAN_ACTION.matcher(output);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count == 0 ? -1 : count;
    }

    private static void writeCsv(Path file, List<Result> results) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            writer.write("domain,problem,hsp_status,hsp_runtime_seconds,hsp_plan_length,"
                + "sat_status,sat_runtime_seconds,sat_plan_length");
            writer.newLine();

            for (Result r : results) {
                writer.write(csv(r.domain) + "," + csv(r.problem) + ","
                    + r.hspStatus + "," + number(r.hspSeconds) + "," + r.hspLength + ","
                    + r.satStatus + "," + number(r.satSeconds) + "," + r.satLength);
                writer.newLine();
            }
        }
    }
        private static String number(double value) {
        return Double.isNaN(value) ? "" : String.format(Locale.ROOT, "%.6f", value);
    }

    private static String csv(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    /**
     * Writes a dependency-free SVG grouped-bar chart. SVG can be opened by a
     * browser or inserted into the report/PDF.
     */
    private static void writeChart(Path file, String domain, String yLabel,
                                   List<Result> results, boolean runtime)
        throws IOException {

        final int width = 1100;
        final int height = 650;
        final int left = 95;
        final int right = 35;
        final int top = 85;
        final int bottom = 175;
        final int plotWidth = width - left - right;
        final int plotHeight = height - top - bottom;

        double max = 0.0;
        for (Result r : results) {
            double h = runtime ? r.hspSeconds : r.hspLength;
            double s = runtime ? r.satSeconds : r.satLength;
            if (Double.isFinite(h) && h > max) max = h;
            if (Double.isFinite(s) && s > max) max = s;
        }
        if (max <= 0.0) max = 1.0;
        max *= 1.12;

                StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
            .append(width).append("\" height=\"").append(height)
            .append("\" viewBox=\"0 0 ").append(width).append(" ").append(height).append("\">\n")
            .append("<rect width=\"100%\" height=\"100%\" fill=\"white\"/>\n")
            .append("<text x=\"").append(width / 2).append("\" y=\"35\" text-anchor=\"middle\" ")
            .append("font-family=\"sans-serif\" font-size=\"21\" font-weight=\"bold\">")
            .append(xml(domain)).append(" — ").append(xml(yLabel)).append("</text>\n");

        // Y axis and horizontal grid.
        for (int tick = 0; tick <= 5; tick++) {
            double value = max * tick / 5.0;
            int y = top + plotHeight - (int) Math.round(plotHeight * tick / 5.0);
            svg.append("<line x1=\"").append(left).append("\" y1=\"").append(y)
                .append("\" x2=\"").append(width - right).append("\" y2=\"").append(y)
                .append("\" stroke=\"#dddddd\"/>\n")
                .append("<text x=\"").append(left - 12).append("\" y=\"").append(y + 5)
                .append("\" text-anchor=\"end\" font-family=\"sans-serif\" font-size=\"12\">")
                .append(String.format(Locale.ROOT, "%.2f", value)).append("</text>\n");
        }

        svg.append("<line x1=\"").append(left).append("\" y1=\"").append(top)
            .append("\" x2=\"").append(left).append("\" y2=\"").append(top + plotHeight)
            .append("\" stroke=\"black\"/><line x1=\"").append(left).append("\" y1=\"")
            .append(top + plotHeight).append("\" x2=\"").append(width - right)
            .append("\" y2=\"").append(top + plotHeight).append("\" stroke=\"black\"/>\n");

        int n = results.size();
        double groupWidth = (double) plotWidth / Math.max(1, n);
        double barWidth = Math.min(28.0, groupWidth * 0.30);

                for (int i = 0; i < n; i++) {
            Result r = results.get(i);
            double h = runtime ? r.hspSeconds : r.hspLength;
            double s = runtime ? r.satSeconds : r.satLength;
            double center = left + (i + 0.5) * groupWidth;

            drawBar(svg, center - barWidth, top, plotHeight, barWidth,
                h, max, "#3977b8");
            drawBar(svg, center, top, plotHeight, barWidth,
                s, max, "#e28b35");

            int labelY = top + plotHeight + 18;
            svg.append("<text x=\"").append((int) center).append("\" y=\"")
                .append(labelY).append("\" transform=\"rotate(55 ")
                .append((int) center).append(" ").append(labelY)
                .append(")\" text-anchor=\"start\" font-family=\"sans-serif\" font-size=\"11\">")
                .append(xml(r.problem)).append("</text>\n");
        }

        // Legend.
        int legendY = height - 25;
        svg.append("<rect x=\"").append(width / 2 - 95).append("\" y=\"")
            .append(legendY - 13).append("\" width=\"14\" height=\"14\" fill=\"#3977b8\"/>")
            .append("<text x=\"").append(width / 2 - 75).append("\" y=\"").append(legendY)
            .append("\" font-family=\"sans-serif\" font-size=\"13\">HSP</text>")
            .append("<rect x=\"").append(width / 2 + 5).append("\" y=\"")
            .append(legendY - 13).append("\" width=\"14\" height=\"14\" fill=\"#e28b35\"/>")
            .append("<text x=\"").append(width / 2 + 25).append("\" y=\"").append(legendY)
            .append("\" font-family=\"sans-serif\" font-size=\"13\">SAT</text>")
            .append("</svg>");

        Files.writeString(file, svg.toString(), StandardCharsets.UTF_8);
    }

    private static void drawBar(StringBuilder svg, double x, int top, int plotHeight,
                                double barWidth, double value, double max, String fill) {
        if (!Double.isFinite(value) || value < 0) return;
        double barHeight = plotHeight * value / max;
        double y = top + plotHeight - barHeight;
        svg.append("<rect x=\"").append(String.format(Locale.ROOT, "%.2f", x))
            .append("\" y=\"").append(String.format(Locale.ROOT, "%.2f", y))
            .append("\" width=\"").append(String.format(Locale.ROOT, "%.2f", barWidth))
            .append("\" height=\"").append(String.format(Locale.ROOT, "%.2f", barHeight))
            .append("\" fill=\"").append(fill).append("\"/>\n");
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;");
    }
}

