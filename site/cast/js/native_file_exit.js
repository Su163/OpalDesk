/** File actions/dialogs handle Escape first. Closing never disconnects the original Cast session. */
export function bindNativeFileExit({doc, button, closeWindow, onError}) {
  let closing = false;
  const close = async () => {
    if (closing) return;
    closing = true;
    try { await closeWindow(); }
    catch { closing = false; onError(); }
  };
  button.addEventListener('click', close);
  doc.addEventListener('keydown', event => {
    if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing || event.repeat || doc.querySelector('dialog[open]')) return;
    const menu = event.target?.closest?.('details.file-menu[open]');
    if (menu) { menu.open = false; menu.querySelector('summary')?.focus(); event.preventDefault(); return; }
    if (event.target?.matches?.('input[type=search]') && event.target.value) return;
    event.preventDefault();
    void close();
  });
}
