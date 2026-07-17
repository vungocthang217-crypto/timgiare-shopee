import { connectSingleShopeeTab } from "./shopee-single-tab.mjs";

const DEBUG_URL = process.env.SHOPEE_EDGE_DEBUG_URL || "http://127.0.0.1:9223";
const session = await connectSingleShopeeTab(DEBUG_URL);
try {
  const currentUrl = await session.evaluate("location.href");
  const targetUrl = String(currentUrl).startsWith(
    "https://affiliate.shopee.vn/offer/custom_link")
    ? "https://affiliate.shopee.vn/offer/product_offer"
    : "https://affiliate.shopee.vn/offer/custom_link";
  await session.navigate(targetUrl);
  await new Promise((resolve) => setTimeout(resolve, 2_000));
  const loggedIn = await session.evaluate(`location.hostname === "affiliate.shopee.vn" &&
    !location.pathname.includes("/buyer/login")`);
  console.log(JSON.stringify({ loggedIn: Boolean(loggedIn), url: await session.evaluate("location.href") }));
} finally {
  await session.close();
}
