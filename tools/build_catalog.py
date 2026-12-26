#!/usr/bin/env python3
"""Builds the channel list bundled with the app: app/src/main/assets/catalog.tsv

Channels, countries, languages and categories come from tvgarden.world.
iptv-org's public database adds logos, and the few request headers some
streams insist on, matched by stream address first and by name second.

The app refreshes the channels itself; run this to update the logos.
"""
import collections, concurrent.futures, json, pathlib, re, time, urllib.error, urllib.request, zlib

ROOT = "https://tvgarden.world/api/tv/"
IPTV = "https://iptv-org.github.io/api/"
OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/catalog.tsv"
# Keep in step with CATEGORIES in data/CatalogFetcher.kt.
CATEGORIES = {
    "animation": "Animation", "auto": "Auto", "business": "Business", "classic": "Classic TV",
    "comedy": "Comedy", "cooking": "Cooking", "culture": "Culture", "documentary": "Documentary",
    "education": "Education", "entertainment": "Entertainment", "family": "Family", "general": "General",
    "kids": "Kids", "legislative": "Parliament", "lifestyle": "Lifestyle", "movies": "Movies",
    "music": "Music", "news": "News", "outdoor": "Outdoor", "public": "Public", "relax": "Relax",
    "religious": "Religious", "science": "Science", "series": "Series", "shop": "Shopping",
    "sports": "Sports", "top-news": "Top news", "travel": "Travel", "weather": "Weather",
}


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0", "Accept-Encoding": "gzip"})
    with urllib.request.urlopen(request, timeout=60) as answer:
        body = answer.read()
    while body[:2] == b"\x1f\x8b":  # stored gzipped, and compressed again
        body = zlib.decompress(body, 47)
    return json.loads(body)


def get_category(url):
    """One category gone from the site must not lose the whole list."""
    try:
        return get(url)
    except urllib.error.HTTPError as error:
        print(f"skipped {url}: {error}")
        return []


def clean(text):
    return re.sub(r"\s+", " ", text or "").strip()


def address(url):
    return url.split("://", 1)[-1].split("?")[0].rstrip("/")


def plain(name):
    return re.sub(r"\W", "", re.sub(r"\(.*?\)", "", name).lower())


def main():
    wanted = {name: ROOT + name + ".json" for name in ("countries_metadata", "languages_metadata")}
    wanted.update({slug: f"{ROOT}categories/{slug}.json" for slug in ("all", "adult")})
    wanted.update({"iptv_" + name: f"{IPTV}{name}.json" for name in ("channels", "streams", "logos")})
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        categories = pool.map(get_category, [f"{ROOT}categories/{slug}.json" for slug in CATEGORIES])
        data = dict(zip(wanted, pool.map(get, wanted.values())))
        data.update(zip(CATEGORIES, categories))

    member = collections.defaultdict(int)
    for bit, slug in enumerate(CATEGORIES):
        for item in data[slug]:
            member[item["nanoid"]] |= 1 << bit
    adult = {item["nanoid"] for item in data["adult"]}

    logos = {}
    for logo in data["iptv_logos"]:
        usable = logo.get("format") in ("PNG", "JPEG", "WebP") and logo["url"].startswith("https://")
        if usable and logo.get("in_use", True):
            logos.setdefault(logo["channel"], logo["url"])
    by_address = {address(stream["url"]): stream for stream in data["iptv_streams"]}
    by_name = {}
    for channel in data["iptv_channels"]:
        for name in [channel["name"], *(channel.get("alt_names") or [])]:
            by_name.setdefault((plain(name), channel["country"].lower()), channel["id"])

    countries, languages, rows, seen = {}, {}, [], set()
    for item in data["all"]:
        urls = [url for url in item["stream_urls"] if re.fullmatch(r"https?://\S+", url)]
        if not urls or not clean(item["name"]) or item["nanoid"] in adult or item["nanoid"] in seen:
            continue
        seen.add(item["nanoid"])
        code = (item["country"] or "").lower()
        iptv_code = "uk" if code == "gb" else code
        streams = [by_address[address(url)] for url in urls if address(url) in by_address]
        known = next((s["channel"] for s in streams if s.get("channel")), None)
        known = known or by_name.get((plain(item["name"]), iptv_code))
        agent = next((s["user_agent"] for s in streams if s.get("user_agent")), "")
        referrer = next((s["referrer"] for s in streams if s.get("referrer")), "")
        country = countries.setdefault(code, len(countries))
        spoken = [languages.setdefault(each.lower(), len(languages)) for each in dict.fromkeys(item["languages"])]
        rows.append((clean(item["name"]), "\t".join([
            item["nanoid"], clean(item["name"]), str(country), str(member[item["nanoid"]]),
            "1" if item["isGeoBlocked"] else "0", ",".join(map(str, spoken)), " ".join(urls),
            logos.get(known, ""), clean(agent), clean(referrer)])))

    lines = [f"freetv\t1\t{int(time.time())}"]
    lines += [f"C\t{c}\t{clean(data['countries_metadata'].get(c.upper(), {}).get('country') or c.upper())}" for c in countries]
    lines += [f"L\t{c}\t{clean(data['languages_metadata'].get(c, {}).get('name') or c)}" for c in languages]
    lines += [f"G\t{slug}\t{name}" for slug, name in CATEGORIES.items()]
    lines += [row for _, row in sorted(rows, key=lambda row: row[0].casefold())]
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    field = lambda n: sum(1 for _, row in rows if row.split("\t")[n])
    print(f"{len(rows)} channels, {len(countries)} countries, {len(languages)} languages; "
          f"{field(7)} logos, {field(8)} user agents, {field(9)} referrers; {OUT.stat().st_size // 1024} KB")


if __name__ == "__main__":
    main()
