import os
from urllib.parse import urlsplit
from playwright.sync_api import expect, sync_playwright


def main():
    expected_api = os.environ["TH5_LOGIN_API"]
    login_url = os.environ["TH5_LOGIN_URL"]
    for url in (expected_api, login_url):
        if urlsplit(url).hostname not in {"localhost", "127.0.0.1", "::1"}:
            raise ValueError("URL E2E phải trỏ localhost")
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=os.getenv("TH5_HEADED") != "1")
        page = browser.new_page(service_workers="block")
        page.set_default_timeout(12000)
        def is_login(req):
            return req.method == "POST" and urlsplit(req.url).path.endswith("/api/auth/login")
        # Stop a login request accidentally pointed at a different backend.
        def route_request(route):
            if is_login(route.request) and route.request.url != expected_api:
                route.abort()
            else:
                route.continue_()
        page.route("**/*", route_request)
        page.goto(login_url)
        page.locator(os.environ["TH5_EMAIL_SELECTOR"]).fill(os.environ["TH5_EMAIL"])
        page.locator(os.environ["TH5_PASSWORD_SELECTOR"]).fill(os.environ["TH5_PASSWORD"])
        with page.expect_response(lambda r: is_login(r.request) and r.url == expected_api) as result:
            page.locator(os.environ["TH5_SUBMIT_SELECTOR"]).click()
        response = result.value
        assert response.status == 200, f"Login HTTP {response.status}"
        data = response.json()
        assert data.get("accessToken") and data["user"]["email"] == os.environ["TH5_EMAIL"]
        expect(page).to_have_url(os.environ["TH5_HOME_URL"])
        expect(page.locator(os.environ["TH5_HOME_SELECTOR"])).to_contain_text(os.environ["TH5_HOME_TEXT"])
        browser.close()
        print("TC-15 PASS | Login and home page verified.")


if __name__ == "__main__":
    main()
