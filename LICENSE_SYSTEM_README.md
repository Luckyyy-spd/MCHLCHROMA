# Photo Booth License System

## Overview
This photo booth app includes a comprehensive license validation system that binds the app to specific devices, preventing unauthorized distribution and usage.

## How It Works

### For End Users:
1. **App Launch**: When the app starts, users see a license validation screen
2. **Device ID Display**: The app shows a unique device fingerprint for admin reference
3. **License Upload**: Users upload a `.lic` license file provided by the administrator
4. **Validation**: The app validates the license against the device fingerprint
5. **Access Granted**: Upon successful validation, users can access the full app functionality

### For Administrators:
1. **Get Device Fingerprint**: Obtain the device fingerprint from the app's license screen
2. **Generate License**: Use the admin tools to create a license file for that specific device
3. **Distribute License**: Send the generated `.lic` file to the device owner
4. **Monitor Usage**: Track license validity and expiry dates

## Admin Tools

### Desktop License Generator
The `LicenseAdminTool.java` file contains a standalone desktop application for generating license files.

#### Compilation:
```bash
# Compile the Java admin tool
javac LicenseAdminTool.java
```

#### Usage:
```bash
# Generate standard license (1 year)
java LicenseAdminTool generate <device_fingerprint> 365 1.0.0 standard

# Generate demo license (7 days)
java LicenseAdminTool demo <device_fingerprint>

# Generate permanent license
java LicenseAdminTool permanent <device_fingerprint>

# Decode existing license
java LicenseAdminTool decode <license_file>
```

#### Example with your device:
```bash
# Generate permanent license for your device
java LicenseAdminTool permanent ZJyV6R9YwsgcIL3JVz017tWdyCelSs8jFKrIowLw4a0=
```

### Android License Generator
The `LicenseGenerator.kt` file provides programmatic license generation within Android apps.

#### Example:
```kotlin
// Generate license for a device
val deviceFingerprint = "abc123def456..." // Get this from the device
val license = LicenseGenerator.generateLicense(deviceFingerprint, 365, "1.0.0", "standard")

// Generate demo license
val demoLicense = LicenseGenerator.generateDemoLicense(deviceFingerprint)

// Generate permanent license
val permanentLicense = LicenseGenerator.generatePermanentLicense(deviceFingerprint)
```

## Security Features

### Device Fingerprinting
- **Android ID**: Unique device identifier
- **Hardware Info**: Manufacturer, model, serial, board, hardware
- **SHA-256 Hashing**: Creates tamper-resistant device signature
- **Offline Operation**: No internet required for validation

### License Encryption
- **AES-256 Encryption**: Industry-standard encryption
- **Random IV**: Each license uses a unique initialization vector
- **Base64 Encoding**: Safe for file transfer and storage

### Validation Checks
- **Device Binding**: License only works on the specific device
- **Expiry Dates**: Licenses can have expiration dates
- **Version Compatibility**: App version checking (optional)
- **Tamper Detection**: Invalid licenses are rejected

## License File Structure

### JSON Format (before encryption):
```json
{
  "device_fingerprint": "abc123def456...",
  "expiry_date": 1704067200000,
  "app_version": "1.0.0",
  "license_type": "standard",
  "issued_date": 1640995200000,
  "license_id": "ABC12345"
}
```

### License Types:
- **demo**: 7-day trial license
- **standard**: Regular license with expiry date
- **permanent**: Never expires
- **custom**: Custom expiry and features

## Configuration

### Secret Key
The system uses a secret key for encryption/decryption. Change this in:
- `LicenseValidationActivity.kt` (line 40)
- `LicenseGenerator.kt` (line 16)
- `LicenseAdminTool.java` (line 20)

**Important**: Use the same secret key across all components!

### Default Secret Key:
```
LanceSamaniego!Photobooth@2k25!
```

## File Structure

```
app/src/main/java/com/photobooth/app/
├── LicenseValidationActivity.kt    # Main license validation screen
├── LicenseGenerator.kt             # Android license generation
└── ...

app/src/main/res/layout/
└── activity_license_validation.xml # License validation UI

LicenseAdminTool.java               # Desktop admin tool (Java)
LicenseAdminTool.kt                 # Desktop admin tool (Kotlin - alternative)
```

## Workflow Example

### 1. Device Setup
1. Install app on target device
2. Launch app → License validation screen appears
3. Copy the device fingerprint (e.g., `abc123def456...`)
4. Send fingerprint to administrator

### 2. License Generation
1. Administrator compiles: `javac LicenseAdminTool.java`
2. Administrator runs: `java LicenseAdminTool generate abc123def456 365 1.0.0 standard`
3. License file `license_abc123de_1640995200000.lic` is generated
4. Send license file to device owner

### 3. License Installation
1. Device owner receives license file
2. In the app, tap "Upload License File"
3. Select the `.lic` file
4. Tap "Validate License"
5. App validates and grants access

## Troubleshooting

### Common Issues:

#### "Invalid license file"
- Check if license is for the correct device
- Verify license hasn't expired
- Ensure license file isn't corrupted

#### "Device fingerprint mismatch"
- License was generated for a different device
- Device hardware has changed significantly
- Generate new license for current device

#### "License expired"
- License has passed its expiry date
- Generate new license with extended expiry
- Or generate permanent license

#### "Error reading license file"
- File format is incorrect
- File is corrupted
- Try re-downloading the license file

## Security Considerations

### Best Practices:
1. **Change Secret Key**: Use a unique secret key for your deployment
2. **Secure Distribution**: Send license files through secure channels
3. **Regular Updates**: Rotate secret keys periodically
4. **Monitor Usage**: Track license activations and usage patterns
5. **Backup Licenses**: Keep records of generated licenses

### Limitations:
- **Factory Reset**: Device fingerprint changes after factory reset
- **Hardware Changes**: Significant hardware changes may invalidate fingerprint
- **Root Access**: Rooted devices may bypass some security measures
- **APK Modification**: Modified APKs may bypass license checks

## Support

For technical support or questions about the license system:
1. Check device fingerprint matches license
2. Verify license hasn't expired
3. Ensure secret key is consistent across all components
4. Test with a fresh license generation

## Version History

- **v1.0**: Initial license system implementation
- Device fingerprinting with hardware characteristics
- AES-256 encryption for license files
- Multiple license types (demo, standard, permanent)
- Desktop admin tool for license generation
- QR code generation for easy device fingerprint sharing
- Java-based admin tool (no Kotlin compiler required)
- Enhanced security with key padding for AES-256 compatibility
