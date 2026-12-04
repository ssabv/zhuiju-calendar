import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

const source = await readFile(new URL("./proxy.js", import.meta.url), "utf8");
const { default: worker } = await import(`data:text/javascript;base64,${Buffer.from(source).toString("base64")}`);

test("legacy login returns only a dummy token and TVDB paths are allowlisted", async () => {
    const requests = [];
    globalThis.fetch = async (input) => {
        requests.push(String(input));
        return Response.json({ data: { token: "relay-token" } });
    };

    const login = await worker.fetch(
        new Request("https://relay.example/tvdb/login", { method: "POST", body: "{}" }),
        { TVDB_API_KEY: "test-key" },
    );
    const unsupported = await worker.fetch(new Request("https://relay.example/tvdb/search?query=show"), { TVDB_API_KEY: "test-key" });

    assert.equal(login.status, 200);
    assert.deepEqual(await login.json(), { data: { token: "relay-placeholder" } });
    assert.equal(unsupported.status, 404);
    assert.deepEqual(requests, []);
});

test("TVDB credentials and bearer token stay server-side", async () => {
    const upstreamRequests = [];
    globalThis.fetch = async (input, init = {}) => {
        upstreamRequests.push({ url: String(input), init });
        if (String(input).endsWith("/login")) {
            assert.deepEqual(JSON.parse(init.body), { apikey: "worker-secret" });
            return Response.json({ data: { token: "server-only-token" } });
        }
        return Response.json({ data: { id: 123 } });
    };

    const response = await worker.fetch(
        new Request("https://relay.example/tvdb/series/123/extended", {
            headers: { "CF-Connecting-IP": "198.51.100.10", Authorization: "Bearer client-placeholder" },
        }),
        { TVDB_API_KEY: "worker-secret" },
    );

    assert.equal(response.status, 200);
    assert.equal(upstreamRequests.length, 2);
    assert.equal(upstreamRequests[0].init.method, "POST");
    assert.equal(upstreamRequests[1].init.headers.Authorization, "Bearer server-only-token");
    assert.equal((await response.json()).data.id, 123);

    const episodeResponse = await worker.fetch(
        new Request("https://relay.example/tvdb/series/123/episodes/default?page=0", {
            headers: { "CF-Connecting-IP": "198.51.100.10", Authorization: "Bearer client-placeholder" },
        }),
        { TVDB_API_KEY: "worker-secret" },
    );
    assert.equal(episodeResponse.status, 200);
    assert.equal(upstreamRequests.length, 3);
    assert.equal(upstreamRequests[2].init.headers.Authorization, "Bearer server-only-token");
});

test("TMDB requests use the fixed API origin and the Worker token", async () => {
    let upstreamRequest;
    globalThis.fetch = async (input, init = {}) => {
        upstreamRequest = { url: String(input), init };
        return Response.json({ page: 1 });
    };

    const response = await worker.fetch(
        new Request("https://relay.example/tmdb/search/multi?query=example", {
            headers: { "CF-Connecting-IP": "198.51.100.25" },
        }),
        { TMDB_API_READ_ACCESS_TOKEN: "tmdb.worker.token" },
    );

    assert.equal(response.status, 200);
    assert.equal(upstreamRequest.url, "https://api.themoviedb.org/3/search/multi?query=example");
    assert.equal(upstreamRequest.init.headers.Authorization, "Bearer tmdb.worker.token");
});

test("unsupported TVDB pagination is rejected and requests are rate limited by IP", async () => {
    globalThis.fetch = async () => Response.json({ data: {} });
    const env = { TVDB_API_KEY: "worker-secret" };
    const unsupported = await worker.fetch(
        new Request("https://relay.example/tvdb/series/123/episodes/default?page=20", {
            headers: { "CF-Connecting-IP": "198.51.100.20" },
        }),
        env,
    );
    assert.equal(unsupported.status, 404);

    let lastResponse;
    for (let index = 0; index < 301; index += 1) {
        lastResponse = await worker.fetch(
            new Request("https://relay.example/tmdb/trending/all/week", {
                headers: { "CF-Connecting-IP": "198.51.100.30" },
            }),
            { TMDB_API_READ_ACCESS_TOKEN: "tmdb.worker.token" },
        );
    }
    assert.equal(lastResponse.status, 429);
    assert.equal(lastResponse.headers.get("Retry-After"), "60");
});