/** A pending initial request can be accepted once it has a learner and an equipment type. */
export function selectableRequest(request) {
 return request?.status === 'NEW' && Boolean(request.equipmentGroupId) && request.studentId != null;
}

/** Equipment types the selected requests need more of than the stock still has. */
export function selectionShortages(selected = [], stock = []) {
 const needed = new Map();
 for (const request of selected) {
  const type = String(request.equipmentGroupId);
  needed.set(type, (needed.get(type) || 0) + Number(request.quantity || 1));
 }
 return stock.filter(type => needed.get(String(type.id)) > Number(type.available))
  .map(type => ({id: String(type.id), name: type.name, required: needed.get(String(type.id)), available: Number(type.available)}));
}
