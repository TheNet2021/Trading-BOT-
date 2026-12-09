import { Request, Response, NextFunction } from "express";
import admin from "firebase-admin";

export interface AuthenticatedRequest extends Request {
  uid?: string;
}

export function createAuthMiddleware(enforceAppCheck: boolean) {
  return async (req: AuthenticatedRequest, res: Response, next: NextFunction): Promise<void> => {
    try {
      const authHeader = req.headers.authorization || "";
      if (!authHeader.startsWith("Bearer ")) {
        res.status(401).json({ error: "Missing Firebase ID Bearer token" });
        return;
      }
      const idToken = authHeader.slice("Bearer ".length).trim();
      const decoded = await admin.auth().verifyIdToken(idToken);
      req.uid = decoded.uid;

      if (enforceAppCheck) {
        const appCheckToken = req.header("X-Firebase-AppCheck");
        if (!appCheckToken) {
          res.status(401).json({ error: "Missing X-Firebase-AppCheck token" });
          return;
        }
        await admin.appCheck().verifyToken(appCheckToken);
      }

      next();
    } catch (err) {
      res.status(401).json({
        error: "Unauthorized",
        detail: err instanceof Error ? err.message : "Token verification failed",
      });
    }
  };
}
