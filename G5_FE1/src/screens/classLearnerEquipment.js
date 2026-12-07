// Status of one device handed over to a learner, as the learner manager sees it.
export function loanState(loan, now = Date.now()) {
 if (loan.openIncident) return {label: 'Có sự cố đang xử lý', tone: 'is-warning'};
 if (loan.returnedAt) return {label: 'Đã trả', tone: ''};
 const due = Date.parse(loan.returnDueAt || '');
 if (Number.isFinite(due) && due < now) return {label: 'Quá hạn trả', tone: 'is-danger'};
 if (loan.returnStatus === 'RETURN_DUE') return {label: 'Chờ thu hồi', tone: 'is-warning'};
 return {label: 'Đang mượn', tone: ''};
}
