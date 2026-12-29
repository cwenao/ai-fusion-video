package com.stonewu.fusion.substrate.v1;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.security.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

// 依据 yinghuo-substrate dce79e50 的 Java 参考实现适配。
public final class CanonV1 {
    private static final long SAFE = 9007199254740991L;
    private final String input;
    private int pos;

    private CanonV1(String input) {
        this.input = input;
    }

    public static Object parse(byte[] data) {
        try {
            return parse(UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString());
        } catch (CharacterCodingException ex) {
            throw new IllegalArgumentException("UTF-8", ex);
        }
    }

    public static Object parse(String data) {
        CanonV1 parser = new CanonV1(data);
        Object result = parser.value();
        parser.skip();
        if (parser.pos != data.length()) {
            throw parser.error();
        }
        return result;
    }

    private IllegalArgumentException error() {
        return new IllegalArgumentException("invalid JSON at " + pos);
    }

    private char peek() {
        return pos < input.length() ? input.charAt(pos) : '\0';
    }

    private boolean take(char c) {
        if (peek() != c) {
            return false;
        }
        pos++;
        return true;
    }

    private void require(char c) {
        if (!take(c)) {
            throw error();
        }
    }

    private void skip() {
        while (" \t\r\n".indexOf(peek()) >= 0) {
            pos++;
        }
    }

    private boolean digit() {
        return peek() >= '0' && peek() <= '9';
    }

    private Object value() {
        skip();
        if (take('{')) {
            Map<String, Object> obj = new TreeMap<>();
            skip();
            if (take('}')) {
                return obj;
            }
            do {
                skip();
                String key = string();
                if (obj.containsKey(key)) {
                    throw error();
                }
                skip();
                require(':');
                obj.put(key, value());
                skip();
            } while (take(','));
            require('}');
            return obj;
        }
        if (take('[')) {
            List<Object> list = new ArrayList<>();
            skip();
            if (take(']')) {
                return list;
            }
            do {
                list.add(value());
                skip();
            } while (take(','));
            require(']');
            return list;
        }
        if (peek() == '"') {
            return string();
        }
        for (String word : List.of("true", "false", "null")) {
            if (input.startsWith(word, pos)) {
                pos += word.length();
                return word.equals("null") ? null : Boolean.valueOf(word);
            }
        }
        int start = pos;
        boolean negative = take('-');
        if (!digit()) {
            throw error();
        }
        if (take('0')) {
            if (negative || digit()) {
                throw error();
            }
        } else {
            while (digit()) {
                pos++;
            }
        }
        if (".eE".indexOf(peek()) >= 0) {
            throw error();
        }
        return integer(Long.parseLong(input.substring(start, pos)));
    }

    static long integer(Object value) {
        if (value instanceof Long || value instanceof Integer) {
            long n = ((Number)value).longValue();
            if (-SAFE <= n && n <= SAFE) {
                return n;
            }
        }
        throw new IllegalArgumentException("unsafe integer");
    }

    private static final String ESCAPES = "\"\\/bfnrt";
    private static final String DECODED = "\"\\/\b\f\n\r\t";

    private static void check(String s) {
        if (!UTF_8.newEncoder().canEncode(s)) {
            throw new IllegalArgumentException("surrogate");
        }
    }

    private String string() {
        require('"');
        StringBuilder s = new StringBuilder();
        while (!take('"')) {
            if (peek() < 32) {
                throw error();
            }
            if (!take('\\')) {
                s.append(input.charAt(pos++));
            } else if (take('u')) {
                int cp = 0;
                for (int i = 0; i < 4; i++) {
                    if (!HexFormat.isHexDigit(peek())) {
                        throw error();
                    }
                    cp = cp * 16 + HexFormat.fromHexDigit(input.charAt(pos++));
                }
                s.append((char)cp);
            } else {
                int e = ESCAPES.indexOf(peek());
                if (e < 0) {
                    throw error();
                }
                s.append(DECODED.charAt(e));
                pos++;
            }
        }
        check(s.toString());
        return s.toString();
    }

    private static String quote(String s) {
        check(s);
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int e = DECODED.indexOf(c);
            if (e >= 0 && c != '/') {
                out.append('\\').append(ESCAPES.charAt(e));
            } else if (c < 32) {
                out.append("\\u00").append(HexFormat.of().toHexDigits((byte)c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }

    public static String encode(Object value) {
        if (value == null || value instanceof Boolean) {
            return String.valueOf(value);
        }
        if (value instanceof String s) {
            return quote(s);
        }
        if (value instanceof List<?> list) {
            var out = new StringJoiner(",", "[", "]");
            for (Object item : list) {
                out.add(encode(item));
            }
            return out.toString();
        }
        if (value instanceof Map<?, ?> map) {
            var out = new StringJoiner(",", "{", "}");
            var keys = new TreeSet<String>();
            for (Object k : map.keySet()) {
                if (!(k instanceof String key)) {
                    throw new IllegalArgumentException("key");
                }
                keys.add(key);
            }
            for (String k : keys) {
                out.add(quote(k) + ":" + encode(map.get(k)));
            }
            return out.toString();
        }
        return Long.toString(integer(value));
    }

    public static byte[] canonical(Object obj) {
        return encode(obj).getBytes(UTF_8);
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object obj) {
        if (!(obj instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("object");
        }
        return (Map<String, Object>) obj;
    }
}
