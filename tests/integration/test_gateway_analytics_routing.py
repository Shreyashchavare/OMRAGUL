import jwt
import time
import urllib.request
import urllib.error

with open("secrets/private_key.pem", "r", encoding="utf-8") as f:
    priv_key = f.read()

payload = {
    "sub": "66666666-6666-6666-6666-666666666666",
    "iss": "http://localhost:8080",
    "roles": ["ROLE_USER"],
    "email": "testuser@omragul.local",
    "username": "testuser",
    "iat": int(time.time()),
    "exp": int(time.time()) + 3600
}
token = jwt.encode(payload, priv_key, algorithm="RS256")

for path in ["/api/analytics/me", "/api/v1/analytics/me", "/api/analytics/dashboard"]:
    req = urllib.request.Request(f"http://localhost:18080{path}", headers={"Authorization": f"Bearer {token}"})
    try:
        with urllib.request.urlopen(req) as resp:
            print(f"{path} -> {resp.status} {resp.read().decode()}")
    except urllib.error.HTTPError as e:
        print(f"{path} -> HTTP {e.code} {e.read().decode()}")
