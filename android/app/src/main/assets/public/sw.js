/**
 * Copyright 2018 Google Inc. All Rights Reserved.
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *     http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// If the loader is already loaded, just stop.
if (!self.define) {
  let registry = {};

  // Used for `eval` and `importScripts` where we can't get script URL by other means.
  // In both cases, it's safe to use a global var because those functions are synchronous.
  let nextDefineUri;

  const singleRequire = (uri, parentUri) => {
    uri = new URL(uri + ".js", parentUri).href;
    return registry[uri] || (
      
        new Promise(resolve => {
          if ("document" in self) {
            const script = document.createElement("script");
            script.src = uri;
            script.onload = resolve;
            document.head.appendChild(script);
          } else {
            nextDefineUri = uri;
            importScripts(uri);
            resolve();
          }
        })
      
      .then(() => {
        let promise = registry[uri];
        if (!promise) {
          throw new Error(`Module ${uri} didn’t register its module`);
        }
        return promise;
      })
    );
  };

  self.define = (depsNames, factory) => {
    const uri = nextDefineUri || ("document" in self ? document.currentScript.src : "") || location.href;
    if (registry[uri]) {
      // Module is already loading or loaded.
      return;
    }
    let exports = {};
    const require = depUri => singleRequire(depUri, uri);
    const specialDeps = {
      module: { uri },
      exports,
      require
    };
    registry[uri] = Promise.all(depsNames.map(
      depName => specialDeps[depName] || require(depName)
    )).then(deps => {
      factory(...deps);
      return exports;
    });
  };
}
define(['./workbox-afac4cd2'], (function (workbox) { 'use strict';

  self.skipWaiting();
  workbox.clientsClaim();
  /**
   * The precacheAndRoute() method efficiently caches and responds to
   * requests for URLs in the manifest.
   * See https://goo.gl/S9QRab
   */
  workbox.precacheAndRoute([{
    "url": "pwa-maskable-512x512.png",
    "revision": "5a7d00ba2565acd8de906cab6e9cc6c1"
  }, {
    "url": "pwa-512x512.png",
    "revision": "974ec277af5d22d8c0461ae24c2ecc1f"
  }, {
    "url": "pwa-192x192.png",
    "revision": "b4f3edb3790d40aca3764c6f9f2075cb"
  }, {
    "url": "index.html",
    "revision": "e12dcd9ce7dc6582b9d233cd9d029af4"
  }, {
    "url": "icon.svg",
    "revision": "f78a1c6b874ea8b57635b159bcc8c4db"
  }, {
    "url": "apple-touch-icon.png",
    "revision": "58a918e9776dd85dc113ddedc20d34d0"
  }, {
    "url": "assets/workbox-window.prod.es5-Bd17z0YL.js",
    "revision": null
  }, {
    "url": "assets/web-cN1fTu4f.js",
    "revision": null
  }, {
    "url": "assets/web-TDZBEdEt.js",
    "revision": null
  }, {
    "url": "assets/web-F_nUcdU6.js",
    "revision": null
  }, {
    "url": "assets/index-a8b-xEQX.css",
    "revision": null
  }, {
    "url": "assets/index-C1v2I8A8.js",
    "revision": null
  }, {
    "url": "apple-touch-icon.png",
    "revision": "58a918e9776dd85dc113ddedc20d34d0"
  }, {
    "url": "icon.svg",
    "revision": "f78a1c6b874ea8b57635b159bcc8c4db"
  }, {
    "url": "pwa-192x192.png",
    "revision": "b4f3edb3790d40aca3764c6f9f2075cb"
  }, {
    "url": "pwa-512x512.png",
    "revision": "974ec277af5d22d8c0461ae24c2ecc1f"
  }, {
    "url": "pwa-maskable-512x512.png",
    "revision": "5a7d00ba2565acd8de906cab6e9cc6c1"
  }, {
    "url": "manifest.json",
    "revision": "ee54e1b5620dda865a30e98a36f456c3"
  }], {});
  workbox.cleanupOutdatedCaches();
  workbox.registerRoute(new workbox.NavigationRoute(workbox.createHandlerBoundToURL("index.html")));
  workbox.registerRoute(/^https:\/\/fonts\.googleapis\.com\/.*/i, new workbox.CacheFirst({
    "cacheName": "google-fonts-cache",
    plugins: [new workbox.ExpirationPlugin({
      maxEntries: 10,
      maxAgeSeconds: 31536000
    }), new workbox.CacheableResponsePlugin({
      statuses: [0, 200]
    })]
  }), 'GET');
  workbox.registerRoute(/^https:\/\/fonts\.gstatic\.com\/.*/i, new workbox.CacheFirst({
    "cacheName": "gstatic-fonts-cache",
    plugins: [new workbox.ExpirationPlugin({
      maxEntries: 10,
      maxAgeSeconds: 31536000
    }), new workbox.CacheableResponsePlugin({
      statuses: [0, 200]
    })]
  }), 'GET');

}));
