"""Authenticated HTTP client shared by the local acceptance scripts."""
import json
import os
from http.cookiejar import CookieJar
from urllib import request


def login():
    client = request.build_opener(request.ProxyHandler({}), request.HTTPCookieProcessor(CookieJar()))
    client.addheaders = [('X-OC-Request', '1')]
    root = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080")
    credentials = {"username": os.getenv("OC_ADMIN_USER", "admin"),
                   "password": os.getenv("OC_ADMIN_PASSWORD", "123456")}
    with client.open(request.Request(root + "/api/session",
                                     headers={"Content-Type": "application/json"},
                                     data=json.dumps(credentials).encode()), timeout=20) as result:
        assert json.load(result)['username'] == credentials['username']
    return client
