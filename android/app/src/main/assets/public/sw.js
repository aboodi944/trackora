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
    "url": "trackora-play-512.png",
    "revision": "ed0d92754259be34a34ab1c72035c440"
  }, {
    "url": "trackora-mark.svg",
    "revision": "6098b956fe3f25ce6a786032dd167108"
  }, {
    "url": "pwa-maskable-512x512.png",
    "revision": "ed0d92754259be34a34ab1c72035c440"
  }, {
    "url": "pwa-512x512.png",
    "revision": "ed0d92754259be34a34ab1c72035c440"
  }, {
    "url": "pwa-192x192.png",
    "revision": "c0ad7e3cf4543265a6fb67a1ea9d3acb"
  }, {
    "url": "index.html",
    "revision": "7f13950984997c50c52190d8227a1f75"
  }, {
    "url": "icon.svg",
    "revision": "6098b956fe3f25ce6a786032dd167108"
  }, {
    "url": "apple-touch-icon.png",
    "revision": "cfe8569907d633de8f8016d2f4a85072"
  }, {
    "url": "assets/workbox-window.prod.es5-Bd17z0YL.js",
    "revision": null
  }, {
    "url": "assets/web-VWAhtu3u.js",
    "revision": null
  }, {
    "url": "assets/web-HI8suTRy.js",
    "revision": null
  }, {
    "url": "assets/web-CZq7q3C0.js",
    "revision": null
  }, {
    "url": "assets/index-Duq4BKFN.css",
    "revision": null
  }, {
    "url": "assets/index-D85nw1iI.js",
    "revision": null
  }, {
    "url": "apple-touch-icon.png",
    "revision": "cfe8569907d633de8f8016d2f4a85072"
  }, {
    "url": "icon.svg",
    "revision": "6098b956fe3f25ce6a786032dd167108"
  }, {
    "url": "pwa-192x192.png",
    "revision": "c0ad7e3cf4543265a6fb67a1ea9d3acb"
  }, {
    "url": "pwa-512x512.png",
    "revision": "ed0d92754259be34a34ab1c72035c440"
  }, {
    "url": "pwa-maskable-512x512.png",
    "revision": "ed0d92754259be34a34ab1c72035c440"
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
