package com.axiom.bluevictron;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class VictronKeyStore {
    private VictronKeyStore() {
    }

    public static Map<String, byte[]> load(File file) throws IOException {
        if (!file.exists()) {
            throw new IOException("file not found");
        }

        Map<String, byte[]> keys = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                String trimmed = stripComment(line).trim();
                if (trimmed.isEmpty()) {
                    continue;
                }

                String[] parts = trimmed.split("\\s*[=@]\\s*|\\s+");
                if (parts.length < 2) {
                    throw new IOException("invalid key line " + lineNumber);
                }

                String address = normalizeAddress(parts[0]);
                String hexKey = normalizeHex(parts[1]);
                if (hexKey.length() != 32) {
                    throw new IOException("invalid AES key length on line " + lineNumber);
                }

                keys.put(address, hexToBytes(hexKey));
            }
        }
        return keys;
    }

    private static String stripComment(String line) {
        int hashIndex = line.indexOf('#');
        return hashIndex >= 0 ? line.substring(0, hashIndex) : line;
    }

    private static String normalizeAddress(String raw) throws IOException {
        String cleaned = raw.trim()
                .replace(":", "")
                .replace("-", "")
                .trim()
                .toLowerCase(Locale.US);
        if (!cleaned.matches("[0-9a-f]{12}")) {
            throw new IOException("invalid MAC address: " + raw);
        }
        return cleaned;
    }

    private static String normalizeHex(String raw) {
        return raw.replace("0x", "")
                .replace("0X", "")
                .replace(":", "")
                .replace("-", "")
                .trim()
                .toLowerCase(Locale.US);
    }

    private static byte[] hexToBytes(String hex) {
        byte[] result = new byte[hex.length() / 2];
        for (int index = 0; index < result.length; index++) {
            int start = index * 2;
            result[index] = (byte) Integer.parseInt(hex.substring(start, start + 2), 16);
        }
        return result;
    }
}
