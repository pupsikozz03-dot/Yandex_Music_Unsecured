// Генератор db.json: объединяет все источники каталога в один файл.
const fs = require('fs');
const path = require('path');
const C = require('./core.js');

const WWW = path.join(__dirname, '..', 'app', 'src', 'main', 'assets', 'www');
const LEGACY = 'https://raw.githubusercontent.com/Hazzz895/FckCensorData/refs/heads/main/';
const V2 = 'https://raw.githubusercontent.com/fcensor-data/FkCensorData/refs/heads/main/';

async function fetchText(url) {
  const r = await fetch(url, { signal: AbortSignal.timeout(30000) });
  if (!r.ok) throw new Error(url + ' -> ' + r.status);
  return r.text();
}

(async () => {
  const [legacyTxt, v2Txt, legacyNamesTxt, v2NamesTxt] = await Promise.all([
    fetchText(LEGACY + 'list.json'),
    fetchText(V2 + 'list_v2.json'),
    fetchText(LEGACY + 'README.md').catch(() => ''),
    fetchText(V2 + 'README.md').catch(() => ''),
  ]);

  const legacy = C.catalog(JSON.parse(legacyTxt));
  const v2 = C.v2Catalog(JSON.parse(v2Txt));
  const names = new Map([...C.markdownNames(legacyNamesTxt), ...C.markdownNames(v2NamesTxt)]);

  // supplemental.js — embedded extras
  const suppSrc = fs.readFileSync(path.join(WWW, 'supplemental.js'), 'utf8');
  const sandbox = {};
  new Function('window', suppSrc)(sandbox);
  const extras = C.supplementalCatalog(sandbox.FKSupplementalCatalog || sandbox.window?.FKSupplementalCatalog);

  const merged = C.mergeCatalog(legacy, v2, names, extras);

  const tracks = [...merged.values()]
    .filter(r => r.title)
    .map(r => ({
      id: r.id,
      title: r.title,
      artists: r.artists || '',
      durationMs: r.durationMs || 0,
      synthetic: !!r.synthetic,
      url: r.url,
    }))
    .sort((a, b) => a.id.localeCompare(b.id));

  const db = {
    project: 'Yandex_Music_Unsecured-Data',
    schemaVersion: 1,
    version: '1.0.0',
    generated: new Date().toISOString(),
    count: tracks.length,
    tracks,
  };

  fs.mkdirSync(path.join(__dirname, '..', 'app', 'src', 'main', 'db'), { recursive: true });
  fs.writeFileSync(path.join(__dirname, '..', 'app', 'src', 'main', 'db', 'db.json'), JSON.stringify(db));
  console.log('tracks:', tracks.length, 'named:', tracks.filter(t => t.title).length);
  const withUrl = tracks.filter(t => t.url).length;
  console.log('with url:', withUrl);
})();
