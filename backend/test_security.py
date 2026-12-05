import os
import unittest
from fastapi.testclient import TestClient

import main


class SecurityAndAuthTests(unittest.TestCase):
    def setUp(self) -> None:
        main._rate_buckets.clear()
        main._login_fail_buckets.clear()
        os.environ["APP_LOGIN_PASSWORD"] = "super-secret-passcode"
        os.environ["APP_API_KEY"] = "android-app-secret"
        os.environ["SESSION_SECRET"] = "test-session-signing-secret-32bytes"
        os.environ["AZURE_SPEECH_KEY"] = ""
        os.environ["AZURE_SPEECH_REGION"] = ""
        os.environ["LOGIN_MAX_ATTEMPTS"] = "3"
        os.environ["RATE_LIMIT_PER_MIN"] = "60"
        self.client = TestClient(main.app)

    def test_landing_page_public_with_security_headers(self) -> None:
        res = self.client.get("/")
        self.assertEqual(res.status_code, 200)
        self.assertIn("splashLoader", res.text)
        self.assertIn("Enter Interpreter", res.text)
        self.assertEqual(res.headers.get("x-content-type-options"), "nosniff")
        self.assertEqual(res.headers.get("x-frame-options"), "DENY")
        self.assertIn("frame-ancestors 'none'", res.headers.get("content-security-policy", ""))

    def test_app_redirects_to_login_when_unauthenticated(self) -> None:
        res = self.client.get("/app", follow_redirects=False)
        self.assertEqual(res.status_code, 302)
        self.assertEqual(res.headers.get("location"), "/login")

    def test_api_endpoints_reject_unauthenticated_requests(self) -> None:
        self.assertEqual(self.client.get("/token").status_code, 401)
        self.assertEqual(
            self.client.post("/simplify", json={"text": "Hello world"}).status_code, 401
        )

    def test_login_sets_httponly_cookie_and_unlocks_app(self) -> None:
        res = self.client.post("/auth/login", json={"password": "super-secret-passcode"})
        self.assertEqual(res.status_code, 200)
        set_cookie = res.headers.get("set-cookie", "")
        self.assertIn("interpreter_session=", set_cookie)
        self.assertIn("HttpOnly", set_cookie)
        self.assertIn("SameSite=lax", set_cookie)

        app_res = self.client.get("/app", follow_redirects=False)
        self.assertEqual(app_res.status_code, 200)
        self.assertIn("Hold to Speak EN", app_res.text)

        # Logout clears access
        out = self.client.post("/auth/logout")
        self.assertEqual(out.status_code, 200)
        self.assertEqual(self.client.get("/app", follow_redirects=False).status_code, 302)

    def test_login_brute_force_protection(self) -> None:
        for _ in range(3):
            r = self.client.post("/auth/login", json={"password": "wrong"})
            self.assertEqual(r.status_code, 401)
        blocked = self.client.post("/auth/login", json={"password": "super-secret-passcode"})
        self.assertEqual(blocked.status_code, 429)

    def test_android_x_app_key_still_authorized(self) -> None:
        res = self.client.post(
            "/simplify",
            headers={"X-App-Key": "android-app-secret"},
            json={"text": "Hello world"},
        )
        self.assertEqual(res.status_code, 200)
        self.assertEqual(res.json(), {"simple_text": "Hello world"})

    def test_xff_spoof_cannot_bypass_login_lockout(self) -> None:
        os.environ["TRUST_PROXY"] = "true"
        try:
            for i in range(3):
                r = self.client.post(
                    "/auth/login",
                    headers={"X-Forwarded-For": f"10.0.0.{i}, 203.0.113.5"},
                    json={"password": "wrong"},
                )
                self.assertEqual(r.status_code, 401)
            blocked = self.client.post(
                "/auth/login",
                headers={"X-Forwarded-For": "10.0.0.99, 203.0.113.5"},
                json={"password": "super-secret-passcode"},
            )
            self.assertEqual(blocked.status_code, 429)
        finally:
            os.environ["TRUST_PROXY"] = "false"

    def test_fail_closed_when_secrets_unset(self) -> None:
        os.environ["APP_LOGIN_PASSWORD"] = ""
        os.environ["APP_API_KEY"] = ""
        os.environ["ALLOW_UNAUTHENTICATED_LOCAL_DEV"] = "false"
        self.assertEqual(self.client.get("/token").status_code, 401)


if __name__ == "__main__":
    unittest.main()
