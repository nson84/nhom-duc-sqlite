export const expenseKinds = [
  { value: "ELECTRICITY", label: "Tiền điện", category: "OPERATING_EXPENSE" },
  { value: "WIFI", label: "Dịch vụ mạng", category: "OPERATING_EXPENSE" },
  { value: "WASTE_COLLECTION", label: "Tiền rác", category: "OPERATING_EXPENSE" },
  { value: "SHIPPING_FEE", label: "Cước vận chuyển", category: "OPERATING_EXPENSE" },
  { value: "DAILY_MEALS", label: "Tiền ăn mỗi ngày", category: "OPERATING_EXPENSE" },
  { value: "BREAK_SNACKS", label: "Tiền nước + bánh kẹo giữa giờ", category: "OPERATING_EXPENSE" },
  { value: "MACHINE_SUPPLIES", label: "Tiền vật tư máy móc", category: "OPERATING_EXPENSE" },
  { value: "REPAIR_MAINTENANCE", label: "Tiền sửa chữa hoặc thay thế bảo dưỡng", category: "MAINTENANCE" },
  { value: "OTHER", label: "Chi khác", category: "OTHER_EXPENSE" },
  { value: "WORKER_PAY", label: "Tiền công thợ", category: "PAYROLL" },
  { value: "HOLIDAY_REWARD", label: "Thưởng lễ", category: "PAYROLL" },
  { value: "PAPER_PAYROLL", label: "Công thợ đã trả đủ từ sổ giấy", category: "PAYROLL" },
] as const;

export type ExpenseKind = (typeof expenseKinds)[number]["value"];

export function isEditablePayrollExpense(description: string | null | undefined): boolean {
  const label = expenseLabelFromDescription(description);
  return label === "Tiền công thợ" || label === "Thưởng lễ";
}

export function expenseLabelFromDescription(description: string | null | undefined): string | null {
  const note = formatExpenseNote(description);
  return expenseKinds.find(({ label }) => note === label || note.startsWith(`${label}: `))?.label ?? null;
}

export function formatExpenseNote(description: string | null | undefined): string {
  const note = (description ?? "").replace(/^Tiền wifi(?=$|: )/u, "Dịch vụ mạng");
  if (!note.startsWith("Cước vận chuyển · Phiếu ")) return note;
  return note.replace(
    /( · Khối lượng )([0-9]+)(\.[0-9]+)?( kg · Tiền hàng )([0-9]+)(\.[0-9]+)?( đ)$/u,
    (_, weightLabel, weight, weightDecimal, amountLabel, amount, amountDecimal, currency) => {
      const groupDigits = (digits: string) => digits.replace(/\B(?=(\d{3})+(?!\d))/g, ",");
      return weightLabel + groupDigits(weight) + (weightDecimal ?? "")
        + amountLabel + groupDigits(amount) + (amountDecimal ?? "") + currency;
    },
  );
}
