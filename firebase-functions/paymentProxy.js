/**
 * Payment Proxy Cloud Functions
 * 
 * These functions act as a server-side proxy for PayMongo API calls.
 * The PayMongo secret key is stored in Firebase Functions config,
 * NOT in the Android app — so it can't be extracted via APK decompilation.
 * 
 * Setup:
 * 1. Set the PayMongo keys:
 *    firebase functions:config:set paymongo.secret_key="sk_live_YOUR_KEY" paymongo.public_key="pk_live_YOUR_KEY"
 * 2. Deploy:
 *    firebase deploy --only functions
 */

const functions = require('firebase-functions');
const https = require('https');

// Read PayMongo keys from Firebase Functions config (server-side only)
const getPayMongoSecretKey = () => {
    const config = functions.config();
    return config.paymongo && config.paymongo.secret_key ? config.paymongo.secret_key : '';
};

/**
 * Creates a PayMongo payment link.
 * Called from the Android app instead of calling PayMongo directly.
 * 
 * Request body: { amount: number, currency: string, description: string }
 * Response: { id: string, checkoutUrl: string } or { error: string }
 */
exports.createPayment = functions.https.onRequest((req, res) => {
    // CORS headers
    res.set('Access-Control-Allow-Origin', '*');
    res.set('Access-Control-Allow-Methods', 'POST, OPTIONS');
    res.set('Access-Control-Allow-Headers', 'Content-Type');

    if (req.method === 'OPTIONS') {
        return res.status(204).send('');
    }

    if (req.method !== 'POST') {
        return res.status(405).json({ error: 'Method not allowed' });
    }

    const secretKey = getPayMongoSecretKey();
    if (!secretKey) {
        return res.status(500).json({ error: 'PayMongo secret key not configured. Run: firebase functions:config:set paymongo.secret_key="YOUR_KEY"' });
    }

    const { amount, currency, description } = req.body;

    if (!amount || !currency) {
        return res.status(400).json({ error: 'Missing required fields: amount, currency' });
    }

    const payload = JSON.stringify({
        data: {
            attributes: {
                amount: parseInt(amount, 10),
                currency: currency || 'PHP',
                description: description || 'Photobooth Payment'
            }
        }
    });

    const auth = Buffer.from(`${secretKey}:`).toString('base64');

    const options = {
        hostname: 'api.paymongo.com',
        port: 443,
        path: '/v1/links',
        method: 'POST',
        headers: {
            'Authorization': `Basic ${auth}`,
            'Content-Type': 'application/json',
            'Content-Length': Buffer.byteLength(payload)
        }
    };

    const apiReq = https.request(options, (apiRes) => {
        let data = '';
        apiRes.on('data', (chunk) => { data += chunk; });
        apiRes.on('end', () => {
            try {
                const json = JSON.parse(data);
                if (apiRes.statusCode >= 200 && apiRes.statusCode < 300 && json.data) {
                    const paymentData = json.data;
                    return res.status(200).json({
                        id: paymentData.id,
                        checkoutUrl: paymentData.attributes.checkout_url
                    });
                } else {
                    console.error('PayMongo error:', data);
                    return res.status(apiRes.statusCode || 500).json({ error: data });
                }
            } catch (e) {
                console.error('Parse error:', e.message);
                return res.status(500).json({ error: 'Failed to parse PayMongo response' });
            }
        });
    });

    apiReq.on('error', (e) => {
        console.error('Request error:', e.message);
        return res.status(500).json({ error: e.message });
    });

    apiReq.write(payload);
    apiReq.end();
});

/**
 * Checks the status of a PayMongo payment link.
 * Called from the Android app to poll payment status.
 * 
 * Request body: { paymentId: string }
 * Response: { status: string } or { error: string }
 */
exports.checkPayment = functions.https.onRequest((req, res) => {
    // CORS headers
    res.set('Access-Control-Allow-Origin', '*');
    res.set('Access-Control-Allow-Methods', 'POST, OPTIONS');
    res.set('Access-Control-Allow-Headers', 'Content-Type');

    if (req.method === 'OPTIONS') {
        return res.status(204).send('');
    }

    if (req.method !== 'POST') {
        return res.status(405).json({ error: 'Method not allowed' });
    }

    const secretKey = getPayMongoSecretKey();
    if (!secretKey) {
        return res.status(500).json({ error: 'PayMongo secret key not configured' });
    }

    const { paymentId } = req.body;
    if (!paymentId) {
        return res.status(400).json({ error: 'Missing required field: paymentId' });
    }

    const auth = Buffer.from(`${secretKey}:`).toString('base64');

    const options = {
        hostname: 'api.paymongo.com',
        port: 443,
        path: `/v1/links/${paymentId}`,
        method: 'GET',
        headers: {
            'Authorization': `Basic ${auth}`
        }
    };

    const apiReq = https.request(options, (apiRes) => {
        let data = '';
        apiRes.on('data', (chunk) => { data += chunk; });
        apiRes.on('end', () => {
            try {
                const json = JSON.parse(data);
                if (apiRes.statusCode >= 200 && apiRes.statusCode < 300 && json.data) {
                    const status = json.data.attributes.status;
                    return res.status(200).json({ status: status });
                } else {
                    console.error('PayMongo status check error:', data);
                    return res.status(apiRes.statusCode || 500).json({ error: data });
                }
            } catch (e) {
                console.error('Parse error:', e.message);
                return res.status(500).json({ error: 'Failed to parse PayMongo response' });
            }
        });
    });

    apiReq.on('error', (e) => {
        console.error('Request error:', e.message);
        return res.status(500).json({ error: e.message });
    });

    apiReq.end();
});
