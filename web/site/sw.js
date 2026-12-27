// Программа всегда открывается из сохранённых файлов и сеть не ждёт: при зависшей связи ожидание давало пустой экран.
// Новая версия скачивается в фоне целиком и включается со следующего запуска. Запросы к TRASSIR сюда не попадают.
// Метку версии ставит deploy/stamp.js по содержимому файлов.
const CACHE = "propusk-c1fac3a180";
const FILES = ["./", "style.css", "app.js", "trassir.js", "photo.js", "store.js", "manifest.webmanifest", "img/icon-192.png",
  "img/splash_day1.webp", "img/splash_day2.webp", "img/splash_night.webp", "img/splash_winter.webp"];
self.addEventListener("install", e => { self.skipWaiting(); e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES.map(f => new Request(f, { cache: "reload" }))))); });
self.addEventListener("activate", e => e.waitUntil(caches.keys().then(k => Promise.all(k.filter(n => n.startsWith("propusk-") && n !== CACHE).map(n => caches.delete(n)))).then(() => self.clients.claim())));
self.addEventListener("fetch", e => {
  if (e.request.method !== "GET" || !e.request.url.startsWith(self.registration.scope)) return;
  e.respondWith(caches.open(CACHE).then(c => c.match(e.request, { ignoreSearch: true })).then(r => r || fetch(e.request)));
});
