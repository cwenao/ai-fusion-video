import { streamObjectMedia } from "./media-playback-stream.mjs";

self.addEventListener("install", (event) => {
  event.waitUntil(self.skipWaiting());
});

self.addEventListener("activate", (event) => {
  event.waitUntil(self.clients.claim());
});

async function pageGrant(clientId, url) {
  const client = await self.clients.get(clientId);
  if (!client) {
    return;
  }
  const { port1, port2 } = new MessageChannel();
  try {
    return await new Promise((resolve) => {
      const timeout = setTimeout(resolve, 5000);
      port1.onmessage = ({ data }) => {
        clearTimeout(timeout);
        resolve(data);
      };
      client.postMessage({ type: "afv-media-grant", url }, [port2]);
    });
  } finally {
    port1.close();
  }
}

self.addEventListener("fetch", (event) => {
  const request = event.request;
  if (!["image", "video", "audio"].includes(request.destination)
    || !new URL(request.url).pathname.endsWith(".afvblob")) {
    return;
  }
  event.respondWith(pageGrant(event.clientId, request.url)
    .then((grant) => streamObjectMedia(request, grant)));
});
