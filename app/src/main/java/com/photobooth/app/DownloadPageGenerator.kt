package com.photobooth.app

/**
 * Generates the HTML download page that users see after scanning the QR code.
 *
 * Extracted from PhotoPreviewActivity to follow single-responsibility principle.
 * This is a pure function with no Android dependencies — easy to test independently.
 */
object DownloadPageGenerator {

    /**
     * Creates a responsive HTML page with download links for colored and B&W photos.
     * Includes a client-side countdown timer that shows "QR code has expired" after [expiryDays] days.
     *
     * @param coloredUrl  URL to the colored photo
     * @param bwUrl       URL to the black & white photo
     * @param logoUrl     Optional URL to the brand logo (shown at top of page)
     * @param createdTimestampSeconds  Unix epoch seconds when the page was created
     * @param expiryDays  Number of days before the link is shown as expired (default 30)
     */
    fun createDownloadPageHTML(
        coloredUrl: String,
        bwUrl: String,
        logoUrl: String? = null,
        createdTimestampSeconds: Long = System.currentTimeMillis() / 1000,
        expiryDays: Long = 30L,
        gifUrl: String? = null,
        loopUrl: String? = null,
    ): String {
        val expirySeconds = expiryDays * 24 * 60 * 60
        val motionCount = listOf(gifUrl, loopUrl).count { !it.isNullOrBlank() }
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover">
    <meta name="theme-color" content="#0e0d0c">
    <title>Your Photos</title>
    <link rel="preconnect" href="https://fonts.googleapis.com">
    <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
    <link href="https://fonts.googleapis.com/css2?family=Cormorant+Garamond:ital,wght@0,500;0,600;1,500&family=Outfit:wght@400;500;600&display=swap" rel="stylesheet">
    <script>
        (function() {
            var created = $createdTimestampSeconds;
            var expirySec = $expirySeconds;
            function updateCountdown() {
                var now = Math.floor(Date.now() / 1000);
                var expiryTime = created + expirySec;
                var expired = now >= expiryTime;
                var content = document.getElementById('download-content');
                var expiredMsg = document.getElementById('expired-message');
                var countdownEl = document.getElementById('countdown');
                if (expired && expiredMsg && content) {
                    expiredMsg.style.display = 'block';
                    content.style.display = 'none';
                    if (countdownEl) countdownEl.style.display = 'none';
                    return;
                }
                if (countdownEl) {
                    var secLeft = expiryTime - now;
                    var days = Math.floor(secLeft / 86400);
                    var hours = Math.floor((secLeft % 86400) / 3600);
                    var mins = Math.floor((secLeft % 3600) / 60);
                    var text = days > 0 ? days + ' day' + (days === 1 ? '' : 's')
                        : (hours > 0 ? hours + ' hour' + (hours === 1 ? '' : 's') + ', ' + mins + ' min'
                        : mins + ' min');
                    countdownEl.textContent = 'Available for ' + text;
                    countdownEl.style.display = 'inline-flex';
                }
            }
            document.addEventListener('DOMContentLoaded', function() {
                updateCountdown();
                setInterval(updateCountdown, 60000);
            });
        })();
    </script>
    <style>
        :root {
            --ink: #161412;
            --paper: #f4efe6;
            --paper-2: #ebe4d8;
            --studio: #0e0d0c;
            --mute: #7a7368;
            --line: rgba(22, 20, 18, 0.12);
            --gold: #b08a5c;
        }
        * { margin: 0; padding: 0; box-sizing: border-box; }
        html, body { min-height: 100%; }
        body {
            font-family: Outfit, -apple-system, BlinkMacSystemFont, sans-serif;
            background: var(--studio);
            color: var(--ink);
            padding: 28px 16px 40px;
        }
        body::before {
            content: "";
            position: fixed;
            inset: 0;
            pointer-events: none;
            background:
                radial-gradient(1200px 500px at 50% -10%, rgba(176, 138, 92, 0.16), transparent 55%),
                repeating-linear-gradient(90deg, rgba(255,255,255,0.015) 0 1px, transparent 1px 72px);
        }
        .frame {
            position: relative;
            width: min(440px, 100%);
            margin: 0 auto;
        }
        .sheet {
            background: var(--paper);
            border-radius: 4px;
            padding: 36px 22px 28px;
            box-shadow: 0 24px 60px rgba(0,0,0,0.45);
        }
        .kicker {
            display: block;
            text-align: center;
            letter-spacing: 0.38em;
            font-size: 10px;
            font-weight: 600;
            color: var(--gold);
            text-transform: uppercase;
            margin-bottom: 10px;
        }
        .header-logo {
            text-align: center;
            margin-bottom: 18px;
        }
        .header-logo img {
            max-width: 148px;
            height: auto;
            display: block;
            margin: 0 auto;
            filter: grayscale(1) contrast(1.05);
        }
        h1 {
            font-family: "Cormorant Garamond", Georgia, serif;
            font-size: 40px;
            font-weight: 500;
            text-align: center;
            letter-spacing: -0.03em;
            line-height: 0.95;
            margin-bottom: 10px;
        }
        .subtitle {
            text-align: center;
            color: var(--mute);
            font-size: 14px;
            margin-bottom: 18px;
        }
        .countdown-wrap {
            text-align: center;
            margin-bottom: 28px;
        }
        .countdown {
            display: none;
            margin: 0 auto;
            padding: 6px 12px;
            border: 1px solid var(--line);
            color: var(--mute);
            font-size: 11px;
            letter-spacing: 0.12em;
            text-transform: uppercase;
            font-weight: 500;
        }
        .hero {
            margin-bottom: 18px;
        }
        .hero .preview-image {
            width: 100%;
            max-height: none;
        }
        .grid {
            display: grid;
            grid-template-columns: ${if (motionCount >= 2) "1fr 1fr" else "1fr"};
            gap: 14px;
            margin-bottom: 14px;
        }
        .card {
            background: var(--paper-2);
            padding: 12px 12px 16px;
        }
        .card.span {
            grid-column: 1 / -1;
        }
        .label {
            font-size: 11px;
            letter-spacing: 0.16em;
            text-transform: uppercase;
            font-weight: 600;
            color: var(--ink);
            margin-bottom: 10px;
            text-align: center;
        }
        .preview-image {
            width: 100%;
            height: auto;
            object-fit: contain;
            display: block;
            background: #ddd6c8;
            margin: 0 auto 12px;
        }
        .download-btn {
            display: block;
            width: 100%;
            text-align: center;
            padding: 11px 12px;
            background: var(--ink);
            color: var(--paper);
            text-decoration: none;
            font-size: 12px;
            font-weight: 600;
            letter-spacing: 0.14em;
            text-transform: uppercase;
        }
        .download-btn:hover { background: #2a2622; }
        .footer {
            margin-top: 28px;
            padding-top: 16px;
            border-top: 1px solid var(--line);
            text-align: center;
        }
        .copyright {
            color: var(--mute);
            font-size: 12px;
        }
        .copyright a {
            color: var(--ink);
            text-decoration: none;
            border-bottom: 1px solid var(--gold);
        }
        .expired-message {
            display: none;
            text-align: center;
            padding: 28px 8px 12px;
        }
        .expired-message h2 {
            font-family: "Cormorant Garamond", Georgia, serif;
            font-size: 32px;
            font-weight: 500;
            margin-bottom: 10px;
        }
        .expired-message p {
            color: var(--mute);
            font-size: 14px;
            line-height: 1.5;
        }
        @media (max-width: 420px) {
            h1 { font-size: 34px; }
            .sheet { padding: 28px 16px 22px; }
            .grid { grid-template-columns: 1fr; }
            .card.span { grid-column: auto; }
        }
    </style>
</head>
<body>
    <div class="frame">
        <div class="sheet">
            <div id="expired-message" class="expired-message">
                <span class="kicker">Photobooth</span>
                <h2>This link has expired</h2>
                <p>Photo links expire after 30 days. Please take a new photo to get a fresh link.</p>
            </div>
            <div id="download-content">
                <span class="kicker">Photobooth</span>
                ${if (logoUrl != null) """<div class="header-logo"><img src="$logoUrl" alt="Logo" /></div>""" else ""}
                <h1>Your photos</h1>
                <p class="subtitle">Save the files you want to keep</p>
                <div class="countdown-wrap">
                    <p id="countdown" class="countdown"></p>
                </div>

                <article class="hero card">
                    <p class="label">Colored</p>
                    <a href="$coloredUrl" target="_blank"><img src="$coloredUrl" alt="Colored Photo" class="preview-image" /></a>
                    <a href="$coloredUrl" download class="download-btn">Download</a>
                </article>

                <article class="hero card">
                    <p class="label">Black &amp; White</p>
                    <a href="$bwUrl" target="_blank"><img src="$bwUrl" alt="Black and White Photo" class="preview-image" /></a>
                    <a href="$bwUrl" download class="download-btn">Download</a>
                </article>

                ${if (motionCount > 0) """
                <div class="grid">
                    ${if (!gifUrl.isNullOrBlank()) """
                    <article class="card">
                        <p class="label">GIF / Boomerang</p>
                        <a href="$gifUrl" target="_blank"><img src="$gifUrl" alt="GIF Boomerang" class="preview-image" /></a>
                        <a href="$gifUrl" download class="download-btn">Download</a>
                    </article>
                    """ else ""}
                    ${if (!loopUrl.isNullOrBlank()) """
                    <article class="card">
                        <p class="label">Loop</p>
                        <a href="$loopUrl" target="_blank"><img src="$loopUrl" alt="Loop" class="preview-image" /></a>
                        <a href="$loopUrl" download class="download-btn">Download</a>
                    </article>
                    """ else ""}
                </div>
                """ else ""}

                <div class="footer">
                    <div class="copyright">
                        Copyright &copy; <a href="https://lancesamaniego.xyz" target="_blank">lancesamaniego.xyz</a>
                    </div>
                </div>
            </div>
        </div>
    </div>
</body>
</html>
        """.trimIndent()
    }
}
