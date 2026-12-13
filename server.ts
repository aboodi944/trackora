import express from 'express';
import { createServer } from 'node:http';
import cors from 'cors';
import { createServer as createViteServer } from 'vite';
import { GoogleGenAI, Type } from '@google/genai';
import { initializeApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import { getFirestore } from 'firebase-admin/firestore';

const AUTH_PROJECT_ID = 'gen-lang-client-0069420886';
const FIRESTORE_DB_ID = 'ai-studio-trackoraenterpri-96851ecb-0a6a-4422-b208-49cb29e18e48';

const adminApp = initializeApp({ projectId: AUTH_PROJECT_ID });
const db = getFirestore(adminApp, FIRESTORE_DB_ID);
const auth = getAuth(adminApp);

async function startServer() {
  const app = express();
  const httpServer = createServer(app);

  const allowedOrigins = [
    'https://ais-dev-i2tcl7dxhiu7um3rf3nqsc-93346054313.europe-west2.run.app',
    'https://ais-pre-i2tcl7dxhiu7um3rf3nqsc-93346054313.europe-west2.run.app',
    'http://localhost:3000',
    'http://127.0.0.1:3000',
  ];

  app.use(cors({
    origin: (origin, callback) => {
      if (!origin || allowedOrigins.includes(origin)) {
        callback(null, true);
      } else {
        callback(null, false);
      }
    },
    credentials: true,
  }));

  app.use('/api', (req, res, next) => {
    const origin = req.get('origin');
    if (origin && !allowedOrigins.includes(origin)) return res.sendStatus(403);
    res.set('Cache-Control', 'no-store');
    next();
  });

  // Durable Firestore transaction-based quota checker per UID (max 10 requests per minute)
  async function checkFirestoreQuota(uid: string): Promise<boolean> {
    const quotaRef = db.collection('quotas').doc(uid);
    const now = Date.now();
    const windowMs = 60000;
    const maxRequests = 10;

    try {
      return await db.runTransaction(async (transaction: any) => {
        const doc = await transaction.get(quotaRef);
        let timestamps: number[] = [];
        if (doc.exists) {
          timestamps = (doc.data()?.timestamps || []) as number[];
        }
        const recent = timestamps.filter((t: number) => now - t < windowMs);
        if (recent.length >= maxRequests) {
          return false;
        }
        recent.push(now);
        transaction.set(quotaRef, { timestamps: recent, uid, updatedAt: now }, { merge: true });
        return true;
      });
    } catch (err) {
      console.error('Firestore quota transaction failed:', err);
      return false; // Fail closed
    }
  }

  // Gemini Label Scan endpoint
  app.post('/api/scan-label', express.json({limit:'7mb'}), async (req, res) => {
    try {
      const authHeader = req.headers.authorization;
      if (!authHeader || !authHeader.startsWith('Bearer ')) {
        return res.status(401).json({ error: 'Unauthorized: Missing or invalid token' });
      }
      const token = authHeader.split('Bearer ')[1];
      if (!token) {
        return res.status(401).json({ error: 'Unauthorized: Empty token' });
      }

      let uid: string;
      try {
        const decoded = await auth.verifyIdToken(token);
        if (decoded.firebase.sign_in_provider !== 'google.com') return res.sendStatus(403);
        uid = decoded.uid;
        if (!uid) throw new Error('Invalid token UID');
      } catch (err) {
        return res.status(403).json({ error: 'Forbidden: Token verification failed' });
      }

      if (process.env.TRACKORA_LABEL_SCAN !== 'enabled' || !process.env.GEMINI_API_KEY) {
        return res.status(503).json({ error: 'Label scanning is unavailable' });
      }
      const allowed = await checkFirestoreQuota(uid);
      if (!allowed) {
        return res.status(429).json({ error: 'Rate limit exceeded: Please wait a moment before scanning another label.' });
      }

      const { imageBase64, mimeType } = req.body;
      if (!imageBase64 || typeof imageBase64 !== 'string') {
        return res.status(400).json({ error: 'Invalid or missing image data' });
      }

      if (imageBase64.length > 8 * 1024 * 1024) {
        return res.status(400).json({ error: 'Image size exceeds maximum allowed limit (5MB)' });
      }

      const validMimes = ['image/jpeg', 'image/png', 'image/webp'];
      const safeMime = mimeType;
      if (!validMimes.includes(safeMime) || !/^[A-Za-z0-9+/]+={0,2}$/.test(imageBase64) ||
          Buffer.byteLength(imageBase64,'base64') > 5 * 1024 * 1024) {
        return res.status(400).json({ error: 'Unsupported or oversized label image' });
      }

      const apiKey = process.env.GEMINI_API_KEY;
      if (!apiKey) {
        return res.status(500).json({ error: 'Gemini API key not configured on server' });
      }

      const ai = new GoogleGenAI({
        apiKey,
        httpOptions: {
          headers: {
            'User-Agent': 'aistudio-build',
          },
        },
      });

      const prompt = `Analyze this IT equipment label, barcode, or device placard image. Extract the following fields as JSON matching the schema: manufacturer, model, serialNumber, category (one of: laptop, desktop, server, network, monitor, mobile, peripheral), processor, ram, storage, operatingSystem. Preserve leading zeros and exact case for serial numbers and model names. If any field is illegible or missing, set its value to null.`;

      const response = await ai.models.generateContent({
        model: 'gemini-3.5-flash-lite',
        contents: [
          {
            inlineData: {
              mimeType: safeMime,
              data: imageBase64,
            },
          },
          {
            text: prompt,
          },
        ],
        config: {
          responseMimeType: 'application/json',
          responseSchema: {
            type: Type.OBJECT,
            properties: {
              manufacturer: { type: Type.STRING, nullable: true, description: 'Manufacturer or brand name' },
              model: { type: Type.STRING, nullable: true, description: 'Model name or number' },
              serialNumber: { type: Type.STRING, nullable: true, description: 'Serial number preserving leading zeros' },
              category: { type: Type.STRING, nullable: true, description: 'Device category: laptop, desktop, server, network, monitor, mobile, peripheral' },
              processor: { type: Type.STRING, nullable: true, description: 'Processor or CPU spec' },
              ram: { type: Type.STRING, nullable: true, description: 'RAM capacity' },
              storage: { type: Type.STRING, nullable: true, description: 'Storage capacity' },
              operatingSystem: { type: Type.STRING, nullable: true, description: 'Operating system' },
            },
          },
        },
      });

      const text = response.text || '{}';
      let parsed = {};
      try {
        parsed = JSON.parse(text);
      } catch {
        parsed = {};
      }

      return res.json({ success: true, data: parsed });
    } catch (error: any) {
      console.error('Label scan failed');
      return res.status(500).json({ error: 'Failed to scan label' });
    }
  });

  if (process.env.NODE_ENV === 'production') {
    app.use(express.static('dist'));
    app.get('*', (_req,res) => res.sendFile('index.html', {root: 'dist'}));
  } else {
    const vite = await createViteServer({ server: { middlewareMode: true, hmr: { server: httpServer } }, appType: 'spa' });
    app.use(vite.middlewares);
  }
  const port = Number(process.env.PORT || 3000);
  httpServer.listen(port, '0.0.0.0', () => {
    console.log(`Full-stack server running on port ${port}`);
  });
}

startServer();
