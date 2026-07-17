import { connectSingleShopeeTab } from "./shopee-single-tab.mjs";

const DEBUG_URL = process.env.SHOPEE_EDGE_DEBUG_URL || "http://127.0.0.1:9223";
const productUrl = process.env.SHOPEE_PRODUCT_URL || "";
if (!productUrl.startsWith("https://shopee.vn/")) {
  throw new Error("Thiếu SHOPEE_PRODUCT_URL hợp lệ");
}
const productIdMatch = productUrl.match(/-i\.(\d+)\.(\d+)(?:[/?#]|$)/) ||
  productUrl.match(/\/product\/(\d+)\/(\d+)(?:[/?#]|$)/);

const session = await connectSingleShopeeTab(DEBUG_URL);
try {
  await session.navigate(productUrl);
  await new Promise((resolve) => setTimeout(resolve, 1_500));
  const expression = `JSON.stringify((() => {
    const blocks = [...document.querySelectorAll('script[type="application/ld+json"]')];
    for (const block of blocks) {
      try {
        const value = JSON.parse(block.textContent);
        const candidates = Array.isArray(value) ? value : [value];
        const product = candidates.find((item) => item && item["@type"] === "Product");
        if (!product) continue;
        const offer = Array.isArray(product.offers) ? product.offers[0] : product.offers;
        const lowPrice = Number(offer?.lowPrice ?? offer?.price);
        const highPrice = Number(offer?.highPrice ?? offer?.price);
        if (!Number.isFinite(lowPrice) || lowPrice < 0 ||
            !Number.isFinite(highPrice) || highPrice < lowPrice) continue;
        const currency = String(offer?.priceCurrency || "VND");
        const formatter = new Intl.NumberFormat("vi-VN");
        const displayPrice = lowPrice === highPrice
          ? formatter.format(lowPrice) + (currency === "VND" ? "₫" : " " + currency)
          : formatter.format(lowPrice) + "₫ – " + formatter.format(highPrice) + "₫";
        return {
          name: String(product.name || document.title).trim(),
          price: lowPrice, lowPrice, highPrice, currency, displayPrice,
          availability: String(offer?.availability || "")
        };
      } catch {}
    }
    return null;
  })())`;

  async function readProduct() {
    for (let attempt = 0; attempt < 32; attempt++) {
      let value = await session.evaluate(expression);
      if (value === "null") value = null;
      if (value) return value;
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
    return null;
  }

  let result = await readProduct();
  if (!result) {
    await session.navigate(productUrl);
    await new Promise((resolve) => setTimeout(resolve, 2_500));
    result = await readProduct();
  }
  if (!result && productIdMatch) {
    const shopId = productIdMatch[1];
    const itemId = productIdMatch[2];
    result = await session.evaluate(`(async () => {
      try {
        const response = await fetch("/api/v4/pdp/get_pc?item_id=${itemId}&shop_id=${shopId}", {
          credentials: "include"
        });
        if (!response.ok) return null;
        const payload = await response.json();
        const item = payload?.data?.item;
        if (!item) return null;
        const prices = (Array.isArray(item.models) ? item.models : [])
          .filter((model) => Number(model.stock) > 0 && Number(model.price) >= 0)
          .map((model) => Number(model.price) / 100000);
        if (!prices.length) {
          const fallbackPrice = Number(item.price_min ?? item.price);
          if (Number.isFinite(fallbackPrice) && fallbackPrice >= 0) {
            prices.push(fallbackPrice / 100000);
          }
        }
        if (!prices.length) return null;
        const lowPrice = Math.min(...prices);
        const highPrice = Math.max(...prices);
        const formatter = new Intl.NumberFormat("vi-VN");
        const displayPrice = lowPrice === highPrice
          ? formatter.format(lowPrice) + "₫"
          : formatter.format(lowPrice) + "₫ – " + formatter.format(highPrice) + "₫";
        return JSON.stringify({
          name: String(item.name || document.title).trim(),
          price: lowPrice, lowPrice, highPrice, currency: "VND", displayPrice,
          availability: Number(item.stock) > 0 ? "InStock" : "OutOfStock"
        });
      } catch {
        return null;
      }
    })()`);
  }
  console.log(result);
} finally {
  await session.close();
}
