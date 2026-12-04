package esum.escm.guidance_server.content;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Finds the PlantUML code blocks of a Markdown file and draws them. */
final class MarkdownDiagrams {
    static final int MAX_SOURCE_BYTES = 1024 * 1024;
    static final int MAX_DIAGRAMS = 30;
    static final String CONTENT_TYPE = "application/json";
    private static final Set<String> PLANT_UML_LANGUAGES = Set.of("plantuml", "puml", "uml");
    private static final Pattern FENCE = Pattern.compile("^([ \\t]*)(`{3,}|~{3,})(.*)$");
    private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n?");
    private static final Pattern LINE_EDGES = Pattern.compile("^[ \\t]+|[ \\t]+$");
    private static final Pattern OUTER_BREAKS = Pattern.compile("^\\n+|\\n+$");
    private static final JsonMapper JSON = new JsonMapper();

    private MarkdownDiagrams() {}

    /** Returns the JSON list of drawn diagrams that is saved with the Markdown block. */
    static byte[] render(String markdown) {
        if (markdown == null || markdown.isBlank()) throw badRequest("Choose a non-empty Markdown file.");
        if (markdown.length() > MAX_SOURCE_BYTES || markdown.getBytes(StandardCharsets.UTF_8).length > MAX_SOURCE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Markdown files must be 1 MB or smaller.");
        }
        // The same diagram can appear more than once. Draw it one time.
        var sources = new LinkedHashMap<String, String>();
        for (String source : plantUmlSources(markdown)) sources.putIfAbsent(key(source), source);
        sources.remove("");
        if (sources.size() > MAX_DIAGRAMS) {
            throw badRequest("A Markdown file can contain up to " + MAX_DIAGRAMS + " PlantUML diagrams.");
        }
        var diagrams = new ArrayList<Map<String, String>>();
        long svgBytes = 0;
        for (var entry : sources.entrySet()) {
            byte[] svg;
            try {
                svg = PlantUmlRenderer.render(complete(entry.getValue()));
            } catch (ResponseStatusException error) {
                // A wrong diagram does not stop the upload. The page shows its code and this message.
                if (error.getStatusCode().value() != 400) throw error;
                diagrams.add(failed(entry.getKey(), error.getReason()));
                continue;
            } catch (IOException | RuntimeException error) {
                diagrams.add(failed(entry.getKey(), null));
                continue;
            }
            svgBytes += svg.length;
            if (svgBytes > ContentFilePolicy.MAX_BYTES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                        "The drawn diagrams of one Markdown file must be 15 MB or smaller in total.");
            }
            diagrams.add(Map.of("source", entry.getKey(), "svg", new String(svg, StandardCharsets.UTF_8)));
        }
        return JSON.writeValueAsBytes(Map.of("diagrams", diagrams));
    }

    private static Map<String, String> failed(String source, String reason) {
        return Map.of("source", source, "error", reason == null ? "PlantUML could not draw this diagram." : reason);
    }

    /** Reads fenced code blocks whose language is plantuml, puml or uml. */
    static List<String> plantUmlSources(String markdown) {
        var sources = new ArrayList<String>();
        String text = LINE_BREAK.matcher(markdown.startsWith("\uFEFF") ? markdown.substring(1) : markdown).replaceAll("\n");
        String marker = null;
        int indent = 0;
        StringBuilder diagram = null;
        for (String line : text.split("\n", -1)) {
            var fence = FENCE.matcher(line);
            boolean isFence = fence.matches();
            if (marker == null) {
                if (!isFence) continue;
                String info = fence.group(3).trim();
                // The text after an opening backtick fence cannot contain a backtick.
                if (fence.group(2).charAt(0) == '`' && info.indexOf('`') >= 0) continue;
                marker = fence.group(2);
                indent = fence.group(1).length();
                String language = info.split("[ \\t]", 2)[0].toLowerCase(Locale.ROOT);
                diagram = PLANT_UML_LANGUAGES.contains(language) ? new StringBuilder() : null;
            } else if (isFence && fence.group(2).charAt(0) == marker.charAt(0)
                    && fence.group(2).length() >= marker.length() && fence.group(3).isBlank()) {
                if (diagram != null) sources.add(diagram.toString());
                marker = null;
                diagram = null;
            } else if (diagram != null) {
                int start = 0;
                while (start < indent && start < line.length() && (line.charAt(start) == ' ' || line.charAt(start) == '\t')) start++;
                diagram.append(line, start, line.length()).append('\n');
            }
        }
        // A code block without a closing fence runs to the end of the file.
        if (diagram != null) sources.add(diagram.toString());
        return sources;
    }

    /**
     * The website finds the drawing of a code block by this text. It makes the same text
     * from the code block: LF line ends, no spaces or tabs around a line, no empty lines around the code.
     */
    static String key(String source) {
        var lines = new ArrayList<String>();
        for (String line : LINE_BREAK.matcher(source).replaceAll("\n").split("\n", -1)) {
            lines.add(LINE_EDGES.matcher(line).replaceAll(""));
        }
        return OUTER_BREAKS.matcher(String.join("\n", lines)).replaceAll("");
    }

    /** Many Markdown files leave out the start and end lines of PlantUML. */
    private static String complete(String source) {
        boolean hasStart = source.lines().anyMatch(line -> line.stripLeading().startsWith("@start"));
        return hasStart ? source : "@startuml\n" + source + (source.endsWith("\n") ? "" : "\n") + "@enduml\n";
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
