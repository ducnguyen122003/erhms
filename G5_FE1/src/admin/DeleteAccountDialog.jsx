import { useEffect, useRef, useState } from 'react';
import { api } from '../api';
import { AdminDialog, AdminMessage } from './AdminUI';

export default function DeleteAccountDialog({ account, onClose, onDeleted, onLogout }) {
 const [deleting, setDeleting] = useState(false);
 const [error, setError] = useState('');
 const request = useRef(null);

 useEffect(() => () => request.current?.abort(), []);

 async function remove() {
  if (request.current) return;
  const controller = new AbortController();
  request.current = controller;
  setDeleting(true);
  setError('');

  try {
   await api('/api/admin/users/' + account.id, { method: 'DELETE', signal: controller.signal });
   if (!controller.signal.aborted) onDeleted();
  } catch (cause) {
   if (controller.signal.aborted) return;
   if (cause.status === 401) onLogout();
   else setError(cause.message);
  } finally {
   request.current = null;
   if (!controller.signal.aborted) setDeleting(false);
  }
 }

 return <AdminDialog title="Xóa tài khoản và dữ liệu liên quan?" onClose={onClose} busy={deleting}>
  <div className="admin-dialog-body" aria-busy={deleting}>
   <p>Tài khoản <strong>{account.fullName}</strong> ({account.email}) và dữ liệu thuộc tài khoản sẽ bị xóa vĩnh viễn.</p>
   <AdminMessage error={error}/>
   <div className="admin-dialog-actions">
    <button type="button" className="admin-secondary" onClick={onClose} disabled={deleting} data-initial-focus>Hủy</button>
    <button type="button" className="admin-danger" onClick={remove} disabled={deleting}>{deleting ? 'Đang xóa…' : 'Xóa tài khoản'}</button>
   </div>
  </div>
 </AdminDialog>;
}
