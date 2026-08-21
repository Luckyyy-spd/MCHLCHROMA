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
        expiryDays: Long = 30L
    ): String {
        val expirySeconds = expiryDays * 24 * 60 * 60
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Download Your Photos</title>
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
                    countdownEl.textContent = 'Link expires in ' + text;
                    countdownEl.style.display = 'block';
                }
            }
            document.addEventListener('DOMContentLoaded', function() {
                updateCountdown();
                setInterval(updateCountdown, 60000);
            });
        })();
    </script>
    <style>
        * {
            margin: 0;
            padding: 0;
            box-sizing: border-box;
        }
        body {
            font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', Arial, sans-serif;
            background: linear-gradient(135deg, #f5f7fa 0%, #c3cfe2 100%);
            min-height: 100vh;
            padding: 20px;
            display: flex;
            flex-direction: column;
            justify-content: center;
            align-items: center;
            color: #333;
        }
        .container {
            background: white;
            border-radius: 16px;
            padding: 48px 40px;
            max-width: 640px;
            width: 100%;
            box-shadow: 0 10px 40px rgba(0,0,0,0.1);
        }
        .header-logo {
            text-align: center;
            margin-bottom: 32px;
        }
        .header-logo img {
            max-width: 200px;
            height: auto;
            display: block;
            margin: 0 auto;
        }
        h1 {
            color: #2c3e50;
            text-align: center;
            margin-bottom: 8px;
            font-size: 32px;
            font-weight: 700;
            letter-spacing: -0.5px;
        }
        .subtitle {
            text-align: center;
            color: #7f8c8d;
            margin-bottom: 40px;
            font-size: 16px;
        }
        .download-item {
            margin-bottom: 24px;
            padding: 24px;
            background: #f8f9fa;
            border-radius: 12px;
            border: 1px solid #e9ecef;
            transition: transform 0.2s, box-shadow 0.2s;
            text-align: center;
        }
        .download-item:hover {
            transform: translateY(-2px);
            box-shadow: 0 4px 12px rgba(0,0,0,0.1);
        }
        .download-item h2 {
            margin: 0 0 16px 0;
            color: #2c3e50;
            font-size: 18px;
            font-weight: 600;
        }
        .preview-image {
            width: 100%;
            max-width: 500px;
            height: auto;
            border-radius: 8px;
            margin-bottom: 16px;
            box-shadow: 0 2px 8px rgba(0,0,0,0.1);
            display: block;
            cursor: pointer;
            transition: transform 0.2s, box-shadow 0.2s;
        }
        .preview-image:hover {
            transform: scale(1.02);
            box-shadow: 0 4px 12px rgba(0,0,0,0.15);
        }
        .download-btn {
            display: inline-block;
            padding: 14px 28px;
            background: #3498db;
            color: white;
            text-decoration: none;
            border-radius: 8px;
            font-weight: 600;
            font-size: 15px;
            transition: background 0.3s, transform 0.2s;
            border: none;
            cursor: pointer;
        }
        .download-btn:hover {
            background: #2980b9;
            transform: translateY(-1px);
        }
        .download-btn:active {
            transform: translateY(0);
        }
        .bw-item {
            border-left: 3px solid #34495e;
        }
        .bw-item .download-btn {
            background: #34495e;
        }
        .bw-item .download-btn:hover {
            background: #2c3e50;
        }
        .video-item {
            border-left: 3px solid #9b59b6;
        }
        .video-item .download-btn {
            background: #9b59b6;
        }
        .video-item .download-btn:hover {
            background: #8e44ad;
        }
        .footer {
            margin-top: 48px;
            padding-top: 24px;
            border-top: 1px solid #e9ecef;
            text-align: center;
        }
        .copyright {
            color: #95a5a6;
            font-size: 13px;
            margin-bottom: 8px;
        }
        .copyright a {
            color: #3498db;
            text-decoration: none;
            transition: color 0.2s;
        }
        .copyright a:hover {
            color: #2980b9;
            text-decoration: underline;
        }
        .expired-message {
            display: none;
            text-align: center;
            padding: 48px 24px;
        }
        .expired-message h2 {
            color: #e74c3c;
            font-size: 24px;
            margin-bottom: 16px;
        }
        .expired-message p {
            color: #7f8c8d;
            font-size: 16px;
        }
        .countdown {
            text-align: center;
            margin-bottom: 24px;
            padding: 12px 20px;
            background: #e8f4fd;
            border-radius: 10px;
            color: #2980b9;
            font-size: 15px;
            font-weight: 600;
        }
        @media (max-width: 640px) {
            .container {
                padding: 32px 24px;
            }
            h1 {
                font-size: 26px;
            }
            .download-item {
                padding: 20px;
            }
        }
    </style>
</head>
<body>
    <div class="container">
        <div id="expired-message" class="expired-message">
            <h2>This QR code has expired</h2>
            <p>Photo links expire after 30 days. Please take a new photo to get a fresh link.</p>
        </div>
        <div id="download-content">
        ${if (logoUrl != null) """<div class="header-logo"><img src="$logoUrl" alt="Logo" /></div>""" else ""}
        <h1>Download Your Photos</h1>
        <p class="subtitle">Select the files you'd like to download</p>
        <p id="countdown" class="countdown" style="display:none;"></p>
        
        <div class="download-item">
            <h2>Colored Photo</h2>
            <a href="$coloredUrl" target="_blank"><img src="$coloredUrl" alt="Colored Photo Preview" class="preview-image" /></a>
            <a href="$coloredUrl" download class="download-btn">Download Colored Photo</a>
        </div>
        
        <div class="download-item bw-item">
            <h2>Black &amp; White Photo</h2>
            <a href="$bwUrl" target="_blank"><img src="$bwUrl" alt="Black &amp; White Photo Preview" class="preview-image" /></a>
            <a href="$bwUrl" download class="download-btn">Download B&W Photo</a>
        </div>
        
        <div class="footer">
            <div class="copyright">
                Copyright &copy; <a href="https://lancesamaniego.xyz" target="_blank">lancesamaniego.xyz</a>
            </div>
        </div>
        </div>
    </div>
</body>
</html>
        """.trimIndent()
    }
}
