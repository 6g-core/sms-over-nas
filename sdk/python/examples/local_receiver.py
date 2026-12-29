"""Loopback-only receipt endpoint for the lab Agent Card."""

from aiohttp import web


async def receive(req):
    data = await req.json()
    if not isinstance(data, dict):
        raise web.HTTPBadRequest()
    return web.json_response(dict(received=True, request_id=data.get("request_id")))


app = web.Application(client_max_size=65536)
app.router.add_post("/A2A/message", receive)
web.run_app(app, host="127.0.0.1", port=18791)
