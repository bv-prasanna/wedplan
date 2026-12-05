import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const app = readFileSync(new URL("../src/app.mjs",import.meta.url),"utf8");
const index = readFileSync(new URL("../index.html",import.meta.url),"utf8");
const styles = readFileSync(new URL("../styles.css",import.meta.url),"utf8");
const headers = readFileSync(new URL("../_headers",import.meta.url),"utf8");

test("each primary workspace has a routed screen",()=>{
 for(const route of ["overview","planning","vendors","finance","vendor","notifications","admin"]){
  assert.ok(app.includes('route==="'+route+'"'),"Missing route "+route);
 }
});
test("planner and booking tabs are represented",()=>{
 for(const tab of ["ceremonies","guests","tasks","budget","catering","enquiries","quotes","bookings","payments"]){
  assert.ok(app.includes('"'+tab+'"'),"Missing tab "+tab);
 }
});
test("source contains real endpoint integrations for each role",()=>{
 for(const path of ["/auth/login","/account/me","/weddings","/vendor-profiles/mine",
                   "/admin/vendors/pending","/admin/summary","/razorpay/orders",
                   "/notifications"]){
  assert.ok(app.includes(path),"Missing integration "+path);
 }
});
test("responsive and accessible outer shell exists",()=>{
 assert.match(index,/name="viewport"/);
 assert.match(index,/aria-live="polite"/);
 assert.match(styles,/@media\(max-width:780px\)/);
 assert.match(styles,/:focus-visible/);
});
test("static CSP forbids inline scripts and framing",()=>{
 assert.match(headers,/script-src 'self'/);
 assert.match(headers,/frame-ancestors 'none'/);
 assert.doesNotMatch(headers,/script-src [^\n]*'unsafe-inline'/);
});
test("mutations send location only when there is short-lived consent",()=>{
 assert.match(app,/method !== "GET" && store.geo/);
 assert.match(app,/Date\.now\(\) - store.geo.at < 300000/);
});

test("finance controls remain administrator-owned and pending statuses are honest",()=>{
 assert.match(app,/\/admin\/refundable-payments/);
 assert.match(app,/\/admin\/refund-requests/);
 assert.match(app,/data-admin-refund/);
 assert.match(app,/deductionPaise/);
 assert.match(app,/Queue approved refund/);
 assert.match(app,/Do not treat this as a completed provider refund/);
 assert.doesNotMatch(app,/data-refund="\+/);
});

test("password recovery uses generic request and one-time confirmation endpoints",()=>{
 assert.match(app,/forgot-password/);
 assert.match(app,/reset-password/);
 assert.match(app,/password-reset\/request/);
 assert.match(app,/password-reset\/confirm/);
 assert.match(app,/If the account exists/);
});
test("browser policy restricts API and image destinations by default",()=>{
 assert.match(headers,/Strict-Transport-Security: max-age=31536000/);
 assert.match(headers,/img-src 'self' data:/);
 assert.match(headers,/connect-src 'self' http:\/\/localhost:8080/);
 assert.doesNotMatch(headers,/connect-src[^;]*https:/);
});
test("access tokens are kept in tab-scoped session storage",()=>{
 assert.match(app,/sessionStorage\.setItem\("wedflow_token"/);
 assert.doesNotMatch(app,/localStorage\.(setItem|getItem)\(["']wedflow_token/);
});

test("email verification and administrator MFA are required before privileged workspaces",()=>{
 for(const route of ["verify-email","mfa-setup","mfa-challenge"]) assert.ok(app.includes('route==="'+route+'"'));
 assert.match(app,/email-verification\/confirm/);
 assert.match(app,/email-verification\/request/);
 assert.match(app,/mfa\/verify/);
 assert.match(app,/mfa\/step-up/);
 assert.match(app,/mfaSetupRequired/);
 assert.match(app,/mfaRequired/);
});
test("financial refund submission requires a fresh authenticator step-up",()=>{
 assert.match(app,/name="stepUpCode"/);
 assert.match(app,/auth\/mfa\/step-up/);
});

test("opaque refresh sessions rotate on expiry and are stored per tab",()=>{
 assert.match(app,/wedflow_refresh_token/);
 assert.match(app,/auth\/refresh/);
 assert.match(app,/refreshInFlight/);
 assert.match(app,/persistTokens\(login\.accessToken,login\.refreshToken\)/);
});
