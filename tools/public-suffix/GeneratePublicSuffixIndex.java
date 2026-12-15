import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.zip.CRC32;

/** Build-time compiler for the pinned, MPL-licensed publicsuffix.org list. */
class GeneratePublicSuffixIndex {
    private static final int MAGIC = 0x53504c32;
    private static final int EXACT = 1;
    private static final int WILDCARD = 2;
    private static final int EXCEPTION = 4;

    public static void main(String[] args) throws IOException {
        var rules = new TreeMap<String, Integer>();
        var platformRules = new ArrayList<String>();
        try (var input = Files.lines(Path.of(args[0]))) {
            input.map(String::trim)
                .filter(rule -> !rule.isEmpty() && !rule.startsWith("//"))
                .forEach(rule -> addRule(rules, platformRules, rule));
        }
        if (rules.isEmpty()) throw new IllegalArgumentException("Empty public suffix list");
        int capacity = Integer.highestOneBit(rules.size() * 2 - 1) << 1;
        int[] buckets = new int[capacity];
        var payload = new ByteArrayOutputStream();
        for (var entry : rules.entrySet()) {
            String suffix = entry.getKey();
            int hash = suffix.hashCode();
            int slot = (hash ^ (hash >>> 16)) & (capacity - 1);
            while (buckets[slot] != 0) slot = (slot + 1) & (capacity - 1);
            buckets[slot] = payload.size() + 1;
            byte[] ascii = suffix.getBytes(StandardCharsets.US_ASCII);
            payload.write(entry.getValue());
            payload.write(ascii.length);
            payload.writeBytes(ascii);
        }

        var body = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(body)) {
            for (int bucket : buckets) output.writeInt(bucket);
            payload.writeTo(output);
        }
        byte[] contents = body.toByteArray();
        var checksum = new CRC32();
        checksum.update(contents);
        Path destination = Path.of(args[1]);
        Files.createDirectories(destination.getParent());
        try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(destination)))) {
            output.writeInt(MAGIC);
            output.writeInt(capacity);
            output.writeInt(contents.length);
            output.writeInt((int) checksum.getValue());
            output.write(contents);
        }
        Files.write(Path.of(args[2]), platformRules, StandardCharsets.UTF_8);
    }

    private static void addRule(TreeMap<String, Integer> rules, List<String> platformRules, String rule) {
        int flag = EXACT;
        String suffix = rule;
        if (rule.startsWith("!")) {
            flag = EXCEPTION;
            suffix = rule.substring(1);
        } else if (rule.startsWith("*.")) {
            flag = WILDCARD;
            suffix = rule.substring(2);
        }
        String ascii;
        try {
            ascii = IDN.toASCII(suffix, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException unsupportedOnBuildJdk) {
            // Preserve the raw rule for Android's IDN implementation, as the text loader did.
            platformRules.add(rule);
            return;
        }
        if (ascii.isEmpty() || ascii.length() > 253 || ascii.endsWith(".")) {
            throw new IllegalArgumentException("Invalid suffix rule " + rule);
        }
        rules.merge(ascii, flag, (old, value) -> old | value);
    }
}
