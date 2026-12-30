import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Properties;

// Runs on the signing runner, separately from Gradle and the checked-out app.
class SignApk {
    static String required(Properties properties, String name) {
        String value = properties.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing keystore property: " + name);
        }
        return value;
    }

    static void run(String storePassword, String keyPassword, String... command) throws Exception {
        var builder = new ProcessBuilder(command).inheritIO();
        var env = builder.environment();
        env.remove("KEYSTORE_BASE64");
        env.remove("KEYSTORE_PROPERTIES_BASE64");
        env.put("APK_STORE_PASSWORD", storePassword);
        env.put("APK_KEY_PASSWORD", keyPassword);
        if (builder.start().waitFor() != 0) {
            throw new IllegalStateException("Signing tool failed");
        }
    }

    public static void main(String[] args) throws Exception {
        String key = System.getenv().getOrDefault("KEYSTORE_BASE64", "").strip();
        String props = System.getenv().getOrDefault("KEYSTORE_PROPERTIES_BASE64", "").strip();
        if (key.isEmpty() || props.isEmpty()) {
            throw new IllegalArgumentException("KEYSTORE_BASE64 and KEYSTORE_PROPERTIES_BASE64 are required");
        }
        var decoder = Base64.getDecoder();
        var properties = new Properties();
        properties.load(new ByteArrayInputStream(decoder.decode(props)));
        String alias = required(properties, "keyAlias");
        String storePassword = required(properties, "storePassword");
        String keyPassword = required(properties, "keyPassword");
        var signer = Path.of(System.getenv("ANDROID_HOME"), "build-tools", "36.0.0", "lib", "apksigner.jar");
        var dir = Files.createTempDirectory("mycalorimeter-signing-");
        var file = dir.resolve("signing.jks");
        try {
            Files.write(file, decoder.decode(key));
            run(storePassword, keyPassword, "java", "-jar", signer.toString(), "sign",
                "--ks", file.toString(), "--ks-key-alias", alias,
                "--ks-pass", "env:APK_STORE_PASSWORD", "--key-pass", "env:APK_KEY_PASSWORD",
                "--v4-signing-enabled", "false", "--out", args[1], args[0]);
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }
}
