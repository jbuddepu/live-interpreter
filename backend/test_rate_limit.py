import os
import unittest
from fastapi.testclient import TestClient

import main


class RateLimiterProxyTest(unittest.TestCase):
    def setUp(self) -> None:
        main._rate_buckets.clear()
        os.environ["RATE_LIMIT_PER_MIN"] = "2"
        os.environ["APP_API_KEY"] = ""
        os.environ["APP_LOGIN_PASSWORD"] = ""
        os.environ["ALLOW_UNAUTHENTICATED_LOCAL_DEV"] = "true"
        os.environ["SIMPLIFY_PROVIDER"] = "none"

    def tearDown(self) -> None:
        os.environ["ALLOW_UNAUTHENTICATED_LOCAL_DEV"] = "false"

    def test_ignores_x_forwarded_for_when_trust_proxy_false(self) -> None:
        os.environ["TRUST_PROXY"] = "false"
        client = TestClient(main.app)

        r1 = client.post("/simplify", json={"text": "One"}, headers={"X-Forwarded-For": "1.1.1.1"})
        r2 = client.post("/simplify", json={"text": "Two"}, headers={"X-Forwarded-For": "2.2.2.2"})
        r3 = client.post("/simplify", json={"text": "Three"}, headers={"X-Forwarded-For": "3.3.3.3"})

        self.assertEqual(r1.status_code, 200)
        self.assertEqual(r2.status_code, 200)
        self.assertEqual(r3.status_code, 429)

    def test_uses_rightmost_hop_x_forwarded_for_when_trust_proxy_true(self) -> None:
        os.environ["TRUST_PROXY"] = "true"
        client = TestClient(main.app)

        r1 = client.post("/simplify", json={"text": "One"}, headers={"X-Forwarded-For": "10.0.0.1, 172.16.0.1"})
        r2 = client.post("/simplify", json={"text": "Two"}, headers={"X-Forwarded-For": "10.0.0.2, 172.16.0.1"})
        r3 = client.post("/simplify", json={"text": "Three"}, headers={"X-Forwarded-For": "10.0.0.3, 172.16.0.1"})
        r_other = client.post("/simplify", json={"text": "Other"}, headers={"X-Forwarded-For": "10.0.0.1, 172.16.0.2"})

        self.assertEqual(r1.status_code, 200)
        self.assertEqual(r2.status_code, 200)
        self.assertEqual(r3.status_code, 429)
        self.assertEqual(r_other.status_code, 200)


if __name__ == "__main__":
    unittest.main()
