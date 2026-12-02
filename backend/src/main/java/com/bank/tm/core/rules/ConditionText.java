package com.bank.tm.core.rules;

import com.bank.tm.core.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Koşul ağacının Excel hücresinde kullanılan okunur yazımı:
 * <pre>
 * [Öğe: STRIDE sınıfı] eşittir "Süreç" VE ([Öğe: internete açık] evet VEYA DEĞİL [Öğe: bölge] şunlardan biri "İç ağ", "DMZ")
 * </pre>
 * VE, VEYA'dan önce bağlanır. Boş metin "koşulsuz (her zaman)" demektir.
 */
public class ConditionText {

    private static final Pattern NUMBER = Pattern.compile("-?\\d{1,9}");

    private final RuleCatalog catalog;

    public ConditionText(RuleCatalog catalog) {
        this.catalog = catalog;
    }

    public String format(JsonNode when) {
        return when == null || when.isNull() || when.isMissingNode() ? "" : format(when, false);
    }

    private String format(JsonNode n, boolean nested) {
        if (n.has("all") || n.has("any")) {
            boolean all = n.has("all");
            JsonNode children = n.get(all ? "all" : "any");
            if (children.size() == 1) return format(children.get(0), nested);
            List<String> parts = new ArrayList<>();
            children.forEach(c -> parts.add(format(c, true)));
            String joined = String.join(all ? " VE " : " VEYA ", parts);
            return nested ? "(" + joined + ")" : joined;
        }
        if (n.has("not")) return "DEĞİL " + format(n.get("not"), true);
        String key = n.path("fact").asText();
        String opName = n.path("op").asText("eq");
        RuleCatalog.Field f = catalog.field(key);
        RuleCatalog.Op op = catalog.operator(opName);
        StringBuilder sb = new StringBuilder("[").append(f == null ? key : f.label()).append("] ")
                .append(op == null ? opName : op.label());
        JsonNode v = n.get("value");
        if (v != null && !v.isNull() && (op == null || !"NONE".equals(op.arity()))) {
            List<String> values = new ArrayList<>();
            if (v.isArray()) v.forEach(x -> values.add(quote(label(f, x.asText()))));
            else values.add(quote(label(f, v.asText())));
            sb.append(' ').append(String.join(", ", values));
        }
        return sb.toString();
    }

    private static String label(RuleCatalog.Field f, String value) {
        if (f == null || f.options() == null) return value;
        return f.options().stream().filter(o -> o.value().equals(value)).map(RuleCatalog.Option::label).findFirst().orElse(value);
    }

    private static String quote(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    /** @return koşul düğümü; metin boşsa null. */
    public JsonNode parse(String text) {
        if (text == null || text.isBlank()) return null;
        Parser p = new Parser(text.replace('“', '"').replace('”', '"'));
        JsonNode out = p.or();
        p.skip();
        if (p.pos < p.s.length()) throw p.error("beklenmeyen ifade");
        return out;
    }

    private final class Parser {
        private final String s;
        private int pos;
        private int depth;

        private Parser(String s) {
            this.s = s;
        }

        JsonNode or() {
            List<JsonNode> parts = new ArrayList<>(List.of(and()));
            while (keyword("VEYA")) parts.add(and());
            return group("any", parts);
        }

        JsonNode and() {
            List<JsonNode> parts = new ArrayList<>(List.of(unary()));
            while (keyword("VE")) parts.add(unary());
            return group("all", parts);
        }

        JsonNode unary() {
            if (++depth > 40) throw error("koşul çok fazla iç içe");
            try {
                if (keyword("DEĞİL") || keyword("DEGIL")) {
                    ObjectNode n = Json.MAPPER.createObjectNode();
                    n.set("not", unary());
                    return n;
                }
                if (symbol('(')) {
                    JsonNode inner = or();
                    if (!symbol(')')) throw error("kapanış parantezi eksik");
                    return inner;
                }
                return predicate();
            } finally {
                depth--;
            }
        }

        JsonNode predicate() {
            if (!symbol('[')) throw error("alan adı köşeli parantez içinde beklenir, ör. [Öğe: bölge]");
            int end = s.indexOf(']', pos);
            if (end < 0) throw error("']' eksik");
            String fieldName = s.substring(pos, end).strip();
            RuleCatalog.Field f = catalog.fieldByLabel(fieldName);
            if (f == null) throw error("bilinmeyen alan '" + fieldName + "'");
            pos = end + 1;
            skip();
            int start = pos;
            while (pos < s.length() && s.charAt(pos) != '"' && s.charAt(pos) != '(' && s.charAt(pos) != ')'
                    && !atKeyword("VE") && !atKeyword("VEYA")) pos++;
            String opText = s.substring(start, pos).strip();
            RuleCatalog.Op op = catalog.operatorByLabel(opText, f.type());
            if (op == null) throw error("'" + f.label() + "' için geçersiz karşılaştırma '" + opText + "'");
            ObjectNode n = Json.MAPPER.createObjectNode();
            n.put("fact", f.key());
            n.put("op", op.name());
            List<String> values = new ArrayList<>();
            if (symbolAhead('"')) {
                do {
                    values.add(string());
                } while (symbol(','));
            }
            if ("NONE".equals(op.arity())) {
                if (!values.isEmpty()) throw error("'" + op.label() + "' değer almaz");
                return n;
            }
            if (values.isEmpty()) throw error("'" + op.label() + "' için tırnak içinde değer gerekli");
            if ("ONE".equals(op.arity()) && values.size() > 1) throw error("'" + op.label() + "' tek değer alır");
            if ("MANY".equals(op.arity())) {
                ArrayNode arr = n.putArray("value");
                values.forEach(v -> arr.add(value(f, v)));
            } else {
                n.set("value", value(f, values.get(0)));
            }
            return n;
        }

        private JsonNode value(RuleCatalog.Field f, String text) {
            if (f.options() != null) {
                RuleCatalog.Option o = RuleCatalog.match(f.options(), text, RuleCatalog.Option::value, RuleCatalog.Option::label);
                if (o == null) {
                    throw error("'" + f.label() + "' için geçersiz değer '" + text + "'. Geçerli değerler: "
                            + String.join(", ", f.options().stream().map(RuleCatalog.Option::label).toList()));
                }
                return f.type() == RuleCatalog.FieldType.BOOL
                        ? Json.MAPPER.getNodeFactory().booleanNode(Boolean.parseBoolean(o.value()))
                        : Json.MAPPER.getNodeFactory().textNode(o.value());
            }
            if (f.type() == RuleCatalog.FieldType.NUMBER) {
                if (!NUMBER.matcher(text.strip()).matches()) throw error("'" + f.label() + "' sayı bekler: '" + text + "'");
                return Json.MAPPER.getNodeFactory().numberNode(Integer.parseInt(text.strip()));
            }
            return Json.MAPPER.getNodeFactory().textNode(text);
        }

        private String string() {
            if (!symbol('"')) throw error("tırnak içinde değer beklenir");
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c != '"') {
                    sb.append(c);
                } else if (pos < s.length() && s.charAt(pos) == '"') {
                    sb.append('"');
                    pos++;
                } else {
                    return sb.toString();
                }
            }
            throw error("kapanış tırnağı eksik");
        }

        private JsonNode group(String kind, List<JsonNode> parts) {
            if (parts.size() == 1) return parts.get(0);
            ObjectNode n = Json.MAPPER.createObjectNode();
            n.putArray(kind).addAll(parts);
            return n;
        }

        void skip() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        private boolean symbolAhead(char c) {
            skip();
            return pos < s.length() && s.charAt(pos) == c;
        }

        private boolean symbol(char c) {
            if (!symbolAhead(c)) return false;
            pos++;
            return true;
        }

        private boolean atKeyword(String word) {
            if (!s.startsWith(word, pos)) return false;
            int end = pos + word.length();
            return (pos == 0 || !Character.isLetter(s.charAt(pos - 1))) && (end >= s.length() || !Character.isLetter(s.charAt(end)));
        }

        private boolean keyword(String word) {
            skip();
            if (!atKeyword(word)) return false;
            pos += word.length();
            return true;
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException("Koşul " + (pos + 1) + ". karakter: " + message);
        }
    }

    /** Yalnızca yazım farkı olan koşulları eşit saymak için. */
    public boolean same(JsonNode a, JsonNode b) {
        return format(a).equals(format(b));
    }
}
