# Print Preview - Standardized Spacing (All Layouts)

## Settings:
- **QR Code Enabled** (`PREF_QR_CODE_ENABLED`): Main QR code setting
- **QR ON PRINT** (`PREF_QR_CODE_BELOW_FOOTER`): "Add QR Below Footer" setting (QR ON PRINT)

---

## STANDARDIZED RULES FOR ALL LAYOUTS:

### Rule 1: QR ENABLED but QR ON PRINT DISABLED
- **QR Shown:** ❌ NO
- **Space After Footer:** **20mm**

### Rule 2: QR DISABLED but QR ON PRINT ENABLED
- **QR Shown:** ✅ YES
- **Space After QR:** **20mm** (30mm if image footer)
- **Total Space:** 
  - **Text Footer:** 25mm QR + 5mm gap + 20mm after = **50mm**
  - **Image Footer:** 25mm QR + 5mm gap + 20mm after + 10mm extra = **60mm**

### Rule 3: QR ENABLED AND QR ON PRINT ENABLED
- **QR Shown:** ✅ YES
- **Space After QR:** **20mm** (30mm if image footer)
- **Total Space:** 
  - **Text Footer:** 25mm QR + 5mm gap + 20mm after = **50mm**
  - **Image Footer:** 25mm QR + 5mm gap + 20mm after + 10mm extra = **60mm**

### Rule 4: QR DISABLED, QR ON PRINT DISABLED
- **QR Shown:** ❌ NO
- **Space After Footer:** **20mm**

---

## DETAILED BREAKDOWN BY LAYOUT:

### SOLO LAYOUT

| QR Enabled | QR ON PRINT | QR Shown? | Space After Footer/QR |
|------------|-------------|-----------|----------------------|
| ✅ | ❌ | ❌ | **20mm** after footer |
| ❌ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ✅ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ❌ | ❌ | ❌ | **20mm** after footer |

### CLASSIC 4 (2x2) LAYOUT

| QR Enabled | QR ON PRINT | QR Shown? | Space After Footer/QR |
|------------|-------------|-----------|----------------------|
| ✅ | ❌ | ❌ | **20mm** after footer |
| ❌ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ✅ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ❌ | ❌ | ❌ | **20mm** after footer |

### TRIO LAYOUT

| QR Enabled | QR ON PRINT | QR Shown? | Space After Footer/QR |
|------------|-------------|-----------|----------------------|
| ✅ | ❌ | ❌ | **20mm** after footer |
| ❌ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ✅ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ❌ | ❌ | ❌ | **20mm** after footer |

### TWIN STRIP (4x2) LAYOUT

| QR Enabled | QR ON PRINT | QR Shown? | Space After Footer/QR |
|------------|-------------|-----------|----------------------|
| ✅ | ❌ | ❌ | **20mm** after footer |
| ❌ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ✅ | ✅ | ✅ | **20mm** after QR (50mm total) |
| ❌ | ❌ | ❌ | **20mm** after footer |

---

## SPACING COMPONENTS:

### When QR is Shown:
- **QR Code Size:** 25mm × 25mm
- **Gap between Footer and QR:** 5mm
- **Space after QR Code:** 20mm
- **Extra Space (Image Footer Only):** 10mm (only when footer type is "image")
- **Total Reserved Space:** 
  - **Text Footer:** 50mm (25mm QR + 5mm gap + 20mm after)
  - **Image Footer:** 60mm (25mm QR + 5mm gap + 20mm after + 10mm extra)

### When QR is NOT Shown:
- **Space after Footer:** 20mm (both text and image footer)

---

## LOGIC SUMMARY:

**For Solo/2x2 Layouts:**
- QR shown if: `qrCodeEnabled OR qrCodeBelowFooter`
- If shown: 50mm total (QR + gap + 20mm after)
- If not shown: 20mm after footer

**For Trio/4x2 Layouts:**
- QR shown if: `qrCodeBelowFooter`
- If shown: 50mm total (QR + gap + 20mm after)
- If not shown: 20mm after footer

---

## RESULT:

✅ **All layouts now have consistent, standardized spacing:**
- **20mm after footer** when QR is not shown
- **20mm after QR code** when QR is shown
- **Even spacing** across all layout types
- **Correct layouts** maintained for all combinations
