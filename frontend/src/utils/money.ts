/** Hiển thị tiền: dấu phẩy ngăn nghìn (75,000,000 đ). */
export function formatMoney(value: number | string | null | undefined): string {
  if (value == null) return "Chưa đủ dữ liệu";
  const amount = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(amount)) {
    return "0 đ";
  }
  const rounded = Math.round(amount);
  const sign = rounded < 0 ? "-" : "";
  const digits = String(Math.abs(rounded)).replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  return `${sign}${digits} đ`;
}

/** Phần giảm khi số tiền còn đúng 500 đồng lẻ sau hàng nghìn. */
export function halfThousandRoundingDiscount(total: number): number {
  return Number(total.toFixed(4)) % 1_000 === 500 ? 500 : 0;
}
