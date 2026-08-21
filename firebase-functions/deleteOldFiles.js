/**
 * Cloud Function to automatically delete files older than 24 hours
 * 
 * Setup:
 * 1. Install Firebase CLI: npm install -g firebase-tools
 * 2. Login: firebase login
 * 3. Initialize: firebase init functions
 * 4. Deploy: firebase deploy --only functions
 */

const functions = require('firebase-functions');
const admin = require('firebase-admin');
admin.initializeApp();

// Run every hour to check for files to delete
exports.deleteOldFiles = functions.pubsub
  .schedule('every 1 hours')
  .onRun(async (context) => {
    const storage = admin.storage();
    const bucket = storage.bucket();
    const [files] = await bucket.getFiles({ prefix: 'photobooth/' });
    
    const now = Date.now();
    const twentyFourHours = 24 * 60 * 60 * 1000; // 24 hours in milliseconds
    let deletedCount = 0;
    
    const deletePromises = files.map(async (file) => {
      try {
        const [metadata] = await file.getMetadata();
        const created = new Date(metadata.timeCreated).getTime();
        const age = now - created;
        
        // Delete if older than 24 hours
        if (age > twentyFourHours) {
          await file.delete();
          deletedCount++;
          console.log(`Deleted: ${file.name} (age: ${Math.round(age / 1000 / 60)} minutes)`);
        }
      } catch (error) {
        console.error(`Error deleting ${file.name}:`, error);
      }
    });
    
    await Promise.all(deletePromises);
    console.log(`Deleted ${deletedCount} old files`);
    return null;
  });

