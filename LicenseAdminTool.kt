import java.io.File
import java.io.FileWriter
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

/**
 * Desktop Admin Tool for generating license files
 * Run this as a standalone Kotlin application to generate license files
 * 
 * Usage:
 * 1. Get device fingerprint from the app
 * 2. Run this tool with the fingerprint
 * 3. Distribute the generated license file to the device
 */

object LicenseAdminTool {
    
    private const val SECRET_KEY = "LanceSamaniego!Photobooth@2k25!" // Must match the key in the app
    
    @JvmStatic
    fun main(args: Array<String>) {
        println("=== Photo Booth License Generator ===")
        println()
        
        if (args.isEmpty()) {
            showUsage()
            return
        }
        
        when (args[0].lowercase()) {
            "generate" -> generateLicense(args)
            "demo" -> generateDemoLicense(args)
            "permanent" -> generatePermanentLicense(args)
            "decode" -> decodeLicense(args)
            else -> showUsage()
        }
    }
    
    private fun showUsage() {
        println("Usage:")
        println("  java -jar LicenseAdminTool.jar generate <device_fingerprint> [expiry_days] [app_version] [license_type]")
        println("  java -jar LicenseAdminTool.jar demo <device_fingerprint>")
        println("  java -jar LicenseAdminTool.jar permanent <device_fingerprint>")
        println("  java -jar LicenseAdminTool.jar decode <license_file>")
        println()
        println("Examples:")
        println("  java -jar LicenseAdminTool.jar generate abc123def456 365 1.0.0 standard")
        println("  java -jar LicenseAdminTool.jar demo abc123def456")
        println("  java -jar LicenseAdminTool.jar permanent abc123def456")
        println("  java -jar LicenseAdminTool.jar decode license.lic")
    }
    
    private fun generateLicense(args: Array<String>) {
        if (args.size < 2) {
            println("Error: Device fingerprint required")
            return
        }
        
        val deviceFingerprint = args[1]
        val expiryDays = if (args.size > 2) args[2].toIntOrNull() ?: 365 else 365
        val appVersion = if (args.size > 3) args[3] else "1.0.0"
        val licenseType = if (args.size > 4) args[4] else "standard"
        
        val license = createLicense(deviceFingerprint, expiryDays, appVersion, licenseType)
        val filename = "license_${deviceFingerprint.take(8)}_${System.currentTimeMillis()}.lic"
        
        saveLicenseToFile(license, filename)
        
        println("License generated successfully!")
        println("Device Fingerprint: $deviceFingerprint")
        println("Expiry Days: $expiryDays")
        println("App Version: $appVersion")
        println("License Type: $licenseType")
        println("License File: $filename")
        println()
        println("Send this license file to the device owner.")
    }
    
    private fun generateDemoLicense(args: Array<String>) {
        if (args.size < 2) {
            println("Error: Device fingerprint required")
            return
        }
        
        val deviceFingerprint = args[1]
        val license = createLicense(deviceFingerprint, 7, "1.0.0", "demo")
        val filename = "demo_license_${deviceFingerprint.take(8)}.lic"
        
        saveLicenseToFile(license, filename)
        
        println("Demo license generated successfully!")
        println("Device Fingerprint: $deviceFingerprint")
        println("Expiry: 7 days")
        println("License File: $filename")
    }
    
    private fun generatePermanentLicense(args: Array<String>) {
        if (args.size < 2) {
            println("Error: Device fingerprint required")
            return
        }
        
        val deviceFingerprint = args[1]
        val license = createLicense(deviceFingerprint, 0, "1.0.0", "permanent")
        val filename = "permanent_license_${deviceFingerprint.take(8)}.lic"
        
        saveLicenseToFile(license, filename)
        
        println("Permanent license generated successfully!")
        println("Device Fingerprint: $deviceFingerprint")
        println("Expiry: Never")
        println("License File: $filename")
    }
    
    private fun decodeLicense(args: Array<String>) {
        if (args.size < 2) {
            println("Error: License file required")
            return
        }
        
        val licenseFile = File(args[1])
        if (!licenseFile.exists()) {
            println("Error: License file not found: $licenseFile")
            return
        }
        
        try {
            val licenseContent = licenseFile.readText()
            val licenseInfo = decodeLicenseInfo(licenseContent)
            println(licenseInfo)
        } catch (e: Exception) {
            println("Error decoding license: ${e.message}")
        }
    }
    
    private fun createLicense(
        deviceFingerprint: String,
        expiryDays: Int,
        appVersion: String,
        licenseType: String
    ): String {
        val expiryDate = if (expiryDays > 0) {
            System.currentTimeMillis() + (expiryDays * 24 * 60 * 60 * 1000L)
        } else {
            Long.MAX_VALUE
        }
        
        val licenseData = buildString {
            appendLine("{")
            appendLine("  \"device_fingerprint\": \"$deviceFingerprint\",")
            appendLine("  \"expiry_date\": $expiryDate,")
            appendLine("  \"app_version\": \"$appVersion\",")
            appendLine("  \"license_type\": \"$licenseType\",")
            appendLine("  \"issued_date\": ${System.currentTimeMillis()},")
            appendLine("  \"license_id\": \"${generateLicenseId()}\"")
            appendLine("}")
        }
        
        return encryptLicense(licenseData)
    }
    
    private fun encryptLicense(licenseContent: String): String {
        val key = SecretKeySpec(SECRET_KEY.toByteArray(), "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        
        val iv = ByteArray(16)
        SecureRandom().nextBytes(iv)
        
        cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv))
        val encryptedBytes = cipher.doFinal(licenseContent.toByteArray())
        
        val result = ByteArray(iv.size + encryptedBytes.size)
        System.arraycopy(iv, 0, result, 0, iv.size)
        System.arraycopy(encryptedBytes, 0, result, iv.size, encryptedBytes.size)
        
        return Base64.getEncoder().encodeToString(result)
    }
    
    private fun decodeLicenseInfo(encryptedLicense: String): String {
        val key = SecretKeySpec(SECRET_KEY.toByteArray(), "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        
        val encryptedBytes = Base64.getDecoder().decode(encryptedLicense)
        val iv = ByteArray(16)
        System.arraycopy(encryptedBytes, 0, iv, 0, 16)
        
        val encryptedData = ByteArray(encryptedBytes.size - 16)
        System.arraycopy(encryptedBytes, 16, encryptedData, 0, encryptedData.size)
        
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv))
        val decryptedBytes = cipher.doFinal(encryptedData)
        val licenseJson = String(decryptedBytes)
        
        return buildString {
            appendLine("License Information:")
            appendLine("==================")
            appendLine(licenseJson)
            appendLine()
            appendLine("Formatted:")
            appendLine("---------")
            
            // Parse and format the JSON
            val lines = licenseJson.split("\n")
            lines.forEach { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("\"") && trimmed.contains(":")) {
                    val parts = trimmed.split(":", 2)
                    if (parts.size == 2) {
                        val key = parts[0].trim().removeSurrounding("\"")
                        val value = parts[1].trim().removeSuffix(",").removeSurrounding("\"")
                        
                        when (key) {
                            "expiry_date" -> {
                                val date = if (value == "9223372036854775807") "Never" else Date(value.toLong())
                                appendLine("$key: $date")
                            }
                            "issued_date" -> {
                                appendLine("$key: ${Date(value.toLong())}")
                            }
                            else -> {
                                appendLine("$key: $value")
                            }
                        }
                    }
                }
            }
        }
    }
    
    private fun generateLicenseId(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val random = SecureRandom()
        return (1..8)
            .map { chars[random.nextInt(chars.length)] }
            .joinToString("")
    }
    
    private fun saveLicenseToFile(licenseContent: String, filename: String) {
        val file = File(filename)
        FileWriter(file).use { writer ->
            writer.write(licenseContent)
        }
        println("License saved to: ${file.absolutePath}")
    }
}
