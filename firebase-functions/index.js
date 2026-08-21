/**
 * Firebase Cloud Functions - Main Entry Point
 * 
 * Exports all cloud functions:
 * - deleteOldFiles: Scheduled cleanup of old photos
 * - createPayment: PayMongo payment link creation proxy
 * - checkPayment: PayMongo payment status check proxy
 */

// Re-export existing cleanup function
const cleanup = require('./deleteOldFiles');
exports.deleteOldFiles = cleanup.deleteOldFiles;

// Re-export payment proxy functions
const payment = require('./paymentProxy');
exports.createPayment = payment.createPayment;
exports.checkPayment = payment.checkPayment;
