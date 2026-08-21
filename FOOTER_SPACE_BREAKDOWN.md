# Footer Space Breakdown - All Layouts

## Settings:
- **QR Code Enabled** (`PREF_QR_CODE_ENABLED`): Main QR code setting
- **Add QR Below Footer** (`PREF_QR_CODE_BELOW_FOOTER`): Specific setting for showing QR below footer

---

## SOLO LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 0mm
- **Image Footer:** 0mm

### Space After Footer → QR Code (when QR shown):
- **All Footer Types:** 5mm gap

### Space After Footer/QR (when QR NOT shown):
- **QR Code Enabled = TRUE, Add QR Below Footer = FALSE:**
  - QR shown: 5mm gap → 25mm QR → 20mm after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = TRUE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = FALSE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = FALSE, Add QR Below Footer = FALSE:**
  - QR NOT shown: **20mm space after footer**

---

## CLASSIC 4 (2x2) LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 0mm
- **Image Footer:** 0mm

### Space After Footer → QR Code (when QR shown):
- **All Footer Types:** 5mm gap

### Space After Footer/QR (when QR NOT shown):
- **QR Code Enabled = TRUE, Add QR Below Footer = FALSE:**
  - QR shown: 5mm gap → 25mm QR → 20mm after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = TRUE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = FALSE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = FALSE, Add QR Below Footer = FALSE:**
  - QR NOT shown: **20mm space after footer**

---

## TRIO LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 7mm (3mm base + 4mm)
- **Image Footer:** 4mm (3mm base + 1mm)

### Space After Footer → QR Code (when QR shown):
- **All Footer Types:** 5mm gap

### Space After Footer/QR (when QR NOT shown):
- **QR Code Enabled = TRUE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm space after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = TRUE, Add QR Below Footer = FALSE:**
  - QR NOT shown: **20mm space after footer**

- **QR Code Enabled = FALSE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm space after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = FALSE, Add QR Below Footer = FALSE:**
  - QR NOT shown: **20mm space after footer**

---

## TWIN STRIP (4x2) LAYOUT

### Space After Main Image → Footer:
- **Text Footer:** 5mm + 2dp (~7-8mm depending on screen density)
- **Image Footer:** 1mm (in print) or 2mm (in preview)

### Space After Footer → QR Code (when QR shown):
- **All Footer Types:** 5mm gap

### Space After Footer/QR (when QR NOT shown):
- **QR Code Enabled = TRUE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm space after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = TRUE, Add QR Below Footer = FALSE:**
  - QR NOT shown: **20mm space after footer**

- **QR Code Enabled = FALSE, Add QR Below Footer = TRUE:**
  - QR shown: 5mm gap → 25mm QR → 20mm space after QR = **50mm total**
  - Space after footer: **50mm** (QR + gap + space after)

- **QR Code Enabled = FALSE, Add QR Below Footer = FALSE:**
  - QR NOT shown: **20mm space after footer**

---

## SUMMARY TABLE

| Layout | QR Enabled | Add QR Below Footer | QR Shown? | Space After Footer |
|--------|------------|---------------------|-----------|-------------------|
| **Solo** | ✅ | ❌ | ✅ | 50mm (QR + gap + space) |
| **Solo** | ✅ | ✅ | ✅ | 50mm (QR + gap + space) |
| **Solo** | ❌ | ✅ | ✅ | 50mm (QR + gap + space) |
| **Solo** | ❌ | ❌ | ❌ | 20mm |
| **2x2** | ✅ | ❌ | ✅ | 50mm (QR + gap + space) |
| **2x2** | ✅ | ✅ | ✅ | 50mm (QR + gap + space) |
| **2x2** | ❌ | ✅ | ✅ | 50mm (QR + gap + space) |
| **2x2** | ❌ | ❌ | ❌ | 20mm |
| **Trio** | ✅ | ✅ | ✅ | 50mm (QR + gap + space after) |
| **Trio** | ✅ | ❌ | ❌ | 20mm |
| **Trio** | ❌ | ✅ | ✅ | 50mm (QR + gap + space after) |
| **Trio** | ❌ | ❌ | ❌ | 20mm |
| **4x2** | ✅ | ✅ | ✅ | 50mm (QR + gap + space after) |
| **4x2** | ✅ | ❌ | ❌ | 20mm |
| **4x2** | ❌ | ✅ | ✅ | 50mm (QR + gap + space after) |
| **4x2** | ❌ | ❌ | ❌ | 20mm |

---

## NOTES:
- **QR Code Size:** 25mm × 25mm (all layouts)
- **Gap between Footer and QR:** 5mm (all layouts, when QR is shown)
- **Space after QR:** 20mm (all layouts)
- **Space after Footer (no QR):** 20mm (all layouts)
