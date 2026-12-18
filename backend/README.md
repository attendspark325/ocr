<div align="center">
<img width="1200" height="475" alt="GHBanner" src="https://ai.google.dev/static/site-assets/images/share-ais-513315318.png" />
</div>

# Run and deploy your AI Studio app

This contains everything you need to run your app locally.

View your app in AI Studio: https://ai.studio/apps/88e73af0-9ebb-4e86-a1d2-300ed5d95a94

## Run Locally

**Prerequisites:**  Node.js


1. Install dependencies:
   `npm install`
2. Set the `GEMINI_API_KEY` in [.env.local](.env.local) to your Gemini API key
3. Run the app:
   `npm run dev`

For Android guest sign-in, set `ENABLE_GUEST_ACCESS=true` on the backend. Guest sessions have the `guest` role: their documents are private, they get `GUEST_PAGE_LIMIT` pages (default 10), library/exams/admin are blocked, and their data is deleted on sign-out or after 7 days. See the repository [Firebase guest presence setup](../README.md#firebase-guest-presence) for Firebase Authentication and Realtime Database configuration.
