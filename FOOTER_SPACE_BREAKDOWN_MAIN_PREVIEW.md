# Footer Space Breakdown - Main Preview

## Settings:
- **QR Code Enabled** (`PREF_QR_CODE_ENABLED`): Main QR code setting
- **Add QR Below Footer** (`PREF_QR_CODE_BELOW_FOOTER`): Specific setting for showing QR below footer

## Important Note:
**QR code is NOT drawn in main preview** - it only appears in print preview and edit footer/header dialogs. However, space is still reserved for QR code when enabled to maintain consistent layout.

---

## SOLO LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 0mm
- **Image Footer:** 0mm

### Space After Footer:
- **QR Code Enabled = TRUE:**
  - QR NOT shown (main preview doesn't display QR)
  - Space after footer: **0mm**

- **QR Code Enabled = FALSE:**
  - Space after footer: **20mm**

**Note:** "Add QR Below Footer" setting does not affect solo layout in main preview.

---

## CLASSIC 4 (2x2) LAYOUT

                                                                ### Space After Main Image → Footer:
                                                                - **Text Footer:** 4mm
- **Image Footer:** 0mm

### Space After Footer:
- **QR Code Enabled = TRUE:**
  - QR NOT shown (main preview doesn't display QR)
  - Space after footer: **1mm** (minimal space for bottom border)

- **QR Code Enabled = FALSE:**
  - Space after footer: **20mm**

**Note:** "Add QR Below Footer" setting does not affect 2x2 layout in main preview.

---

## TRIO LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 7mm (3mm base + 4mm)
- **Image Footer:** 4mm (3mm base + 1mm)

### Space After Footer:
- **All QR Settings:**
  - QR NOT shown (main preview doesn't display QR)
  - Space after footer: **0mm** (no space after footer for trio in main preview)

---

## TWIN STRIP (4x2) LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 5mm + 2dp (~7-8mm depending on screen density)
- **Image Footer:** 1mm

### Space After Footer:
- **All QR Settings:**
  - QR NOT shown (main preview doesn't display QR)
  - Space after footer: **0mm** (no space after footer for 4x2 in main preview)

---

## SUMMARY TABLE

| Layout | QR Enabled | Add QR Below Footer | QR Shown? | Space After Footer |
|--------|------------|---------------------|-----------|-------------------|
| **Solo** | ✅ | ❌ | ❌ | 0mm |
| **Solo** | ✅ | ✅ | ❌ | 0mm |
| **Solo** | ❌ | ❌ | ❌ | 20mm |
| **Solo** | ❌ | ✅ | ❌ | 20mm |
| **2x2** | ✅ | ❌ | ❌ | 1mm |
| **2x2** | ✅ | ✅ | ❌ | 1mm |
| **2x2** | ❌ | ❌ | ❌ | 20mm |
| **2x2** | ❌ | ✅ | ❌ | 20mm |
| **Trio** | ✅ | ✅ | ❌ | 0mm |
| **Trio** | ✅ | ❌ | ❌ | 0mm |
| **Trio** | ❌ | ✅ | ❌ | 0mm |
| **Trio** | ❌ | ❌ | ❌ | 0mm |
| **4x2** | ✅ | ✅ | ❌ | 0mm |
| **4x2** | ✅ | ❌ | ❌ | 0mm |
| **4x2** | ❌ | ✅ | ❌ | 0mm |
| **4x2** | ❌ | ❌ | ❌ | 0mm |

---

## KEY DIFFERENCES FROM PRINT PREVIEW:

1. **QR Code Display:**
   - Main Preview: QR code is **NOT drawn** (space may be reserved)
   - Print Preview: QR code **IS drawn** when enabled

2. **Space After Footer (when QR enabled):**
   - Solo: 0mm (main preview) vs 50mm (print preview with QR)
   - 2x2: 1mm (main preview) vs 50mm (print preview with QR)
   - Trio/4x2: 20mm (main preview, no QR reserved) vs 50mm with QR shown (print preview)

3. **Space After Footer (when QR disabled):**
   - Solo: 20mm (main preview) vs 20mm (print preview)
   - 2x2: 20mm (main preview) vs 20mm (print preview)
   - Trio: 0mm (main preview) vs 20mm (print preview)
   - 4x2: 0mm (main preview) vs 20mm (print preview)

---

## NOTES:
- **QR Code Size:** 25mm × 25mm (when reserved/displayed)
- **Gap between Footer and QR:** 5mm (when QR space is reserved)
- **Space after QR:** 20mm (when QR space is reserved)
- **Main Preview:** QR code is never visually displayed, but space is reserved for trio/4x2 when "Add QR Below Footer" is enabled
- **Bottom Border:** 5mm for solo/2x2/trio, 0mm for 4x2 (included in calculations above)
