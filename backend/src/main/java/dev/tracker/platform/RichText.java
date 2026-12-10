package dev.tracker.platform;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Validates rich text as ProseMirror JSON against an allow-list (ADR-0011), so stored text can't
 * carry markup, scripts or dangerous links — XSS is prevented by construction, not by filtering
 * HTML. Returns a plain-text projection for search and notifications.
 */
public final class RichText {

    public static final int MAX_JSON_CHARS = 100_000;
    private static final int MAX_DEPTH = 12;

    /** Node types and the attributes each may carry. Matches the Tiptap editor configuration. */
    private static final Map<String, Set<String>> NODES = Map.ofEntries(
            Map.entry("doc", Set.of()),
            Map.entry("paragraph", Set.of()),
            Map.entry("text", Set.of()),
            Map.entry("heading", Set.of("level")),
            Map.entry("bulletList", Set.of()),
            Map.entry("orderedList", Set.of("start", "type")),
            Map.entry("listItem", Set.of()),
            Map.entry("blockquote", Set.of()),
            Map.entry("codeBlock", Set.of("language")),
            Map.entry("hardBreak", Set.of()),
            Map.entry("horizontalRule", Set.of()));

    private static final Map<String, Set<String>> MARKS = Map.of(
            "bold", Set.of(),
            "italic", Set.of(),
            "strike", Set.of(),
            "underline", Set.of(),
            "code", Set.of(),
            "link", Set.of("href", "target", "rel", "class"));

    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto");
    private static final Set<String> BLOCKS = Set.of("paragraph", "heading", "blockquote", "codeBlock", "listItem");

    private RichText() {}

    public static final class InvalidRichTextException extends IllegalArgumentException {
        InvalidRichTextException(String message) {
            super("Invalid rich text: " + message);
        }
    }

    /** @return the plain text of a valid document */
    public static String validate(JsonNode doc) {
        if (doc.toString().length() > MAX_JSON_CHARS) {
            throw new InvalidRichTextException("document too large");
        }
        if (!"doc".equals(doc.path("type").asString(""))) {
            throw new InvalidRichTextException("the root must be a doc node");
        }
        StringBuilder text = new StringBuilder();
        node(doc, 0, text);
        return text.toString().strip();
    }

    private static void node(JsonNode node, int depth, StringBuilder text) {
        if (depth > MAX_DEPTH) {
            throw new InvalidRichTextException("nested too deeply");
        }
        if (!node.isObject()) {
            throw new InvalidRichTextException("nodes must be objects");
        }
        String type = node.path("type").asString("");
        Set<String> attrs = NODES.get(type);
        if (attrs == null) {
            throw new InvalidRichTextException("node type '" + type + "' is not allowed");
        }
        allowedKeys(node, Set.of("type", "attrs", "content", "text", "marks"), type);
        checkAttrs(node.path("attrs"), attrs, type);
        if ("heading".equals(type)) {
            int level = node.path("attrs").path("level").asInt(0);
            if (level < 1 || level > 3) {
                throw new InvalidRichTextException("headings are levels 1–3");
            }
        }
        if ("text".equals(type)) {
            if (!node.path("text").isString()) {
                throw new InvalidRichTextException("text nodes need text");
            }
            text.append(node.path("text").asString());
            node.path("marks").forEach(RichText::mark);
            return;
        }
        if ("hardBreak".equals(type)) {
            text.append('\n');
        }
        if (node.has("text") || node.has("marks")) {
            throw new InvalidRichTextException("only text nodes carry text or marks");
        }
        JsonNode content = node.path("content");
        if (!content.isMissingNode() && !content.isArray()) {
            throw new InvalidRichTextException("content must be a list");
        }
        for (JsonNode child : content) {
            node(child, depth + 1, text);
        }
        if (BLOCKS.contains(type)) {
            text.append('\n');
        }
    }

    private static void mark(JsonNode mark) {
        String type = mark.path("type").asString("");
        Set<String> attrs = MARKS.get(type);
        if (attrs == null) {
            throw new InvalidRichTextException("mark '" + type + "' is not allowed");
        }
        allowedKeys(mark, Set.of("type", "attrs"), type);
        checkAttrs(mark.path("attrs"), attrs, type);
        if ("link".equals(type)) {
            String href = mark.path("attrs").path("href").asString("");
            String scheme;
            try {
                scheme = URI.create(href).getScheme();
            } catch (IllegalArgumentException e) {
                throw new InvalidRichTextException("link is not a valid URL");
            }
            if (scheme == null || !LINK_SCHEMES.contains(scheme.toLowerCase())) {
                throw new InvalidRichTextException("links must be http, https or mailto");
            }
        }
    }

    private static void allowedKeys(JsonNode node, Set<String> allowed, String type) {
        for (String key : node.propertyNames()) {
            if (!allowed.contains(key)) {
                throw new InvalidRichTextException("'" + key + "' is not allowed on " + type);
            }
        }
    }

    private static void checkAttrs(JsonNode attrs, Set<String> allowed, String type) {
        if (attrs.isMissingNode() || attrs.isNull()) {
            return;
        }
        if (!attrs.isObject()) {
            throw new InvalidRichTextException("attrs must be an object");
        }
        for (String key : attrs.propertyNames()) {
            if (!allowed.contains(key)) {
                throw new InvalidRichTextException("attribute '" + key + "' is not allowed on " + type);
            }
            JsonNode value = attrs.get(key);
            if (!(value.isNull() || value.isString() || value.isNumber())) {
                throw new InvalidRichTextException("attribute values must be text or numbers");
            }
        }
    }
}
