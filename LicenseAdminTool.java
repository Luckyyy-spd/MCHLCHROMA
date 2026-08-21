import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Date;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Desktop Admin Tool for generating license files
 * Run this as a standalone Java application to generate license files
 * 
 * Usage:
 * 1. Get device fingerprint from the app
 * 2. Run this tool with the fingerprint
 * 3. Distribute the generated license file to the device
 */

public class LicenseAdminTool {
    
    private static final String SECRET_KEY = "LanceSamaniego!Photobooth@2k25!"; // Must match the key in the app
    
    public static void main(String[] args) {
        System.out.println("=== Photo Booth License Generator ===");
        System.out.println();
        
        if (args.length == 0) {
            showUsage();
            return;
        }
        
        switch (args[0].toLowerCase()) {
            case "generate":
                generateLicense(args);
                break;
            case "demo":
                generateDemoLicense(args);
                break;
            case "permanent":
                generatePermanentLicense(args);
                break;
            case "decode":
                decodeLicense(args);
                break;
            default:
                showUsage();
        }
    }
    
    private static void showUsage() {
        System.out.println("Usage:");
        System.out.println("  java LicenseAdminTool generate <device_fingerprint> [expiry_days] [app_version] [license_type]");
        System.out.println("  java LicenseAdminTool demo <device_fingerprint>");
        System.out.println("  java LicenseAdminTool permanent <device_fingerprint>");
        System.out.println("  java LicenseAdminTool decode <license_file>");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  java LicenseAdminTool generate abc123def456 365 1.0.0 standard");
        System.out.println("  java LicenseAdminTool demo abc123def456");
        System.out.println("  java LicenseAdminTool permanent abc123def456");
        System.out.println("  java LicenseAdminTool decode license.lic");
    }
    
    private static void generateLicense(String[] args) {
        if (args.length < 2) {
            System.out.println("Error: Device fingerprint required");
            return;
        }
        
        String deviceFingerprint = args[1];
        int expiryDays = args.length > 2 ? Integer.parseInt(args[2]) : 365;
        String appVersion = args.length > 3 ? args[3] : "1.0.0";
        String licenseType = args.length > 4 ? args[4] : "standard";
        
        String license = createLicense(deviceFingerprint, expiryDays, appVersion, licenseType);
        String safeId = fingerprintId(deviceFingerprint);
        String filename = "license_" + safeId + "_" + System.currentTimeMillis() + ".lic";
        
        File out = saveLicenseToFile(license, filename);
        
        System.out.println("License generated successfully!");
        System.out.println("Device Fingerprint: " + deviceFingerprint);
        System.out.println("Expiry Days: " + expiryDays);
        System.out.println("App Version: " + appVersion);
        System.out.println("License Type: " + licenseType);
        System.out.println("License File: " + out.getName());
        System.out.println();
        System.out.println("Send this license file to the device owner.");
    }
    
    private static void generateDemoLicense(String[] args) {
        if (args.length < 2) {
            System.out.println("Error: Device fingerprint required");
            return;
        }
        
        String deviceFingerprint = args[1];
        String license = createLicense(deviceFingerprint, 7, "1.0.0", "demo");
        String shortId = fingerprintId(deviceFingerprint);
        String filename = "demo_license_" + shortId + ".lic";
        
        File out = saveLicenseToFile(license, filename);
        
        System.out.println("Demo license generated successfully!");
        System.out.println("Device Fingerprint: " + deviceFingerprint);
        System.out.println("Expiry: 7 days");
        System.out.println("License File: " + out.getName());
    }
    
    private static void generatePermanentLicense(String[] args) {
        if (args.length < 2) {
            System.out.println("Error: Device fingerprint required");
            return;
        }
        
        String deviceFingerprint = args[1];
        String license = createLicense(deviceFingerprint, 0, "1.0.0", "permanent");
        String shortId = fingerprintId(deviceFingerprint);
        String filename = "permanent_license_" + shortId + ".lic";
        
        File out = saveLicenseToFile(license, filename);
        
        System.out.println("Permanent license generated successfully!");
        System.out.println("Device Fingerprint: " + deviceFingerprint);
        System.out.println("Expiry: Never");
        System.out.println("License File: " + out.getName());
    }
    
    private static void decodeLicense(String[] args) {
        if (args.length < 2) {
            System.out.println("Error: License file required");
            return;
        }
        
        File licenseFile = new File(args[1]);
        if (!licenseFile.exists()) {
            System.out.println("Error: License file not found: " + licenseFile);
            return;
        }
        
        try {
            String licenseContent = new String(java.nio.file.Files.readAllBytes(licenseFile.toPath()));
            String licenseInfo = decodeLicenseInfo(licenseContent);
            System.out.println(licenseInfo);
        } catch (Exception e) {
            System.out.println("Error decoding license: " + e.getMessage());
        }
    }
    
    private static String createLicense(String deviceFingerprint, int expiryDays, String appVersion, String licenseType) {
        long expiryDate = expiryDays > 0 ? 
            System.currentTimeMillis() + (expiryDays * 24L * 60 * 60 * 1000) : 
            Long.MAX_VALUE;
        
        StringBuilder licenseData = new StringBuilder();
        licenseData.append("{\n");
        licenseData.append("  \"device_fingerprint\": \"").append(deviceFingerprint).append("\",\n");
        licenseData.append("  \"expiry_date\": ").append(expiryDate).append(",\n");
        licenseData.append("  \"app_version\": \"").append(appVersion).append("\",\n");
        licenseData.append("  \"license_type\": \"").append(licenseType).append("\",\n");
        licenseData.append("  \"issued_date\": ").append(System.currentTimeMillis()).append(",\n");
        licenseData.append("  \"license_id\": \"").append(generateLicenseId()).append("\"\n");
        licenseData.append("}");
        
        return encryptLicense(licenseData.toString());
    }
    
    private static String encryptLicense(String licenseContent) {
        try {
            // Pad the key to 32 bytes for AES-256
            byte[] keyBytes = SECRET_KEY.getBytes();
            byte[] paddedKey = new byte[32];
            System.arraycopy(keyBytes, 0, paddedKey, 0, Math.min(keyBytes.length, 32));
            SecretKeySpec key = new SecretKeySpec(paddedKey, "AES");
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            
            byte[] iv = new byte[16];
            new SecureRandom().nextBytes(iv);
            
            cipher.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(iv));
            byte[] encryptedBytes = cipher.doFinal(licenseContent.getBytes());
            
            byte[] result = new byte[iv.length + encryptedBytes.length];
            System.arraycopy(iv, 0, result, 0, iv.length);
            System.arraycopy(encryptedBytes, 0, result, iv.length, encryptedBytes.length);
            
            return Base64.getEncoder().encodeToString(result);
        } catch (Exception e) {
            throw new RuntimeException("Error encrypting license", e);
        }
    }
    
    private static String decodeLicenseInfo(String encryptedLicense) {
        try {
            // Pad the key to 32 bytes for AES-256
            byte[] keyBytes = SECRET_KEY.getBytes();
            byte[] paddedKey = new byte[32];
            System.arraycopy(keyBytes, 0, paddedKey, 0, Math.min(keyBytes.length, 32));
            SecretKeySpec key = new SecretKeySpec(paddedKey, "AES");
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            
            byte[] encryptedBytes = Base64.getDecoder().decode(encryptedLicense);
            byte[] iv = new byte[16];
            System.arraycopy(encryptedBytes, 0, iv, 0, 16);
            
            byte[] encryptedData = new byte[encryptedBytes.length - 16];
            System.arraycopy(encryptedBytes, 16, encryptedData, 0, encryptedData.length);
            
            cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
            byte[] decryptedBytes = cipher.doFinal(encryptedData);
            String licenseJson = new String(decryptedBytes);
            
            StringBuilder result = new StringBuilder();
            result.append("License Information:\n");
            result.append("==================\n");
            result.append(licenseJson).append("\n");
            result.append("\nFormatted:\n");
            result.append("---------\n");
            
            // Parse and format the JSON
            String[] lines = licenseJson.split("\n");
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.startsWith("\"") && trimmed.contains(":")) {
                    String[] parts = trimmed.split(":", 2);
                    if (parts.length == 2) {
                        String jsonKey = parts[0].trim().replaceAll("\"", "");
                        String value = parts[1].trim().replaceAll(",", "").replaceAll("\"", "");
                        
                        switch (jsonKey) {
                            case "expiry_date":
                                if (value.equals("9223372036854775807")) {
                                    result.append(jsonKey).append(": Never\n");
                                } else {
                                    result.append(jsonKey).append(": ").append(new Date(Long.parseLong(value))).append("\n");
                                }
                                break;
                            case "issued_date":
                                result.append(jsonKey).append(": ").append(new Date(Long.parseLong(value))).append("\n");
                                break;
                            default:
                                result.append(jsonKey).append(": ").append(value).append("\n");
                        }
                    }
                }
            }
            
            return result.toString();
        } catch (Exception e) {
            return "Error decoding license: " + e.getMessage();
        }
    }
    
    private static String generateLicenseId() {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        SecureRandom random = new SecureRandom();
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            result.append(chars.charAt(random.nextInt(chars.length())));
        }
        return result.toString();
    }
    
    private static File saveLicenseToFile(String licenseContent, String filename) {
        try {
            // Create Licenses directory if it doesn't exist
            File licensesDir = new File("Licenses");
            if (!licensesDir.exists()) {
                licensesDir.mkdirs();
            }
            
            // Sanitize filename for filesystem safety
            String safeName = sanitizeForFilename(filename);
            // Save license file in Licenses folder
            File file = new File(licensesDir, safeName);
            try (FileWriter writer = new FileWriter(file)) {
                writer.write(licenseContent);
            }
            System.out.println("License saved to: " + file.getAbsolutePath());
            return file;
        } catch (IOException e) {
            System.out.println("Error saving license file: Licenses" + File.separator + filename + " (" + e.getMessage() + ")");
            // Fallback: save in current directory
            try {
                String fallbackName = sanitizeForFilename(filename);
                File fallback = new File(fallbackName);
                try (FileWriter writer = new FileWriter(fallback)) {
                    writer.write(licenseContent);
                }
                System.out.println("Saved to current directory as: " + fallback.getAbsolutePath());
                return fallback;
            } catch (IOException ex) {
                System.out.println("Fallback save failed: " + ex.getMessage());
                return new File(filename);
            }
        }
    }

    // Replace any non-alphanumeric, dash, underscore, or dot with underscore
    private static String sanitizeForFilename(String input) {
        if (input == null) return "license";
        String cleaned = input.replaceAll("[^A-Za-z0-9._-]", "_");
        // Collapse consecutive underscores
        cleaned = cleaned.replaceAll("_+", "_");
        // Trim to max length (Windows limit ~255, keep conservative 100)
        if (cleaned.length() > 100) {
            cleaned = cleaned.substring(0, 100);
        }
        // Avoid names that are only extension or empty
        if (cleaned.equals("") || cleaned.equals(".lic")) {
            cleaned = "license";
        }
        return cleaned;
    }

    // Create a safe, short ID from the fingerprint (first 8 base64url chars)
    private static String fingerprintId(String fingerprint) {
        if (fingerprint == null) return "id";
        // Convert to base64url-like safe set
        String urlSafe = fingerprint.replace('+', '-').replace('/', '_').replace('=', '_');
        if (urlSafe.length() > 8) urlSafe = urlSafe.substring(0, 8);
        return sanitizeForFilename(urlSafe);
    }
}
