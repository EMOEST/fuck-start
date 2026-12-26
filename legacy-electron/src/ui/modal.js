// Glass modal dialog. Returns a Promise that resolves with the clicked button id,
// or null when dismissed (Esc / backdrop / cancel).

export function openModal({ title, bodyHTML = '', buttons = [], onMount }) {
  return new Promise((resolve) => {
    const root = document.createElement('div');
    root.className = 'modal-root';
    root.innerHTML = `
      <div class="modal-backdrop"></div>
      <div class="modal-panel" role="dialog" aria-modal="true">
        <h3 class="modal-title"></h3>
        <div class="modal-body">${bodyHTML}</div>
        <div class="modal-actions"></div>
      </div>`;
    root.querySelector('.modal-title').textContent = title || '';
    const actionsEl = root.querySelector('.modal-actions');

    let done = false;
    const close = (result) => {
      if (done) return;
      done = true;
      window.removeEventListener('keydown', onKey, true);
      root.classList.add('is-leaving');
      setTimeout(() => root.remove(), 140);
      resolve(result);
    };

    for (const b of buttons) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'lg-btn modal-btn';
      if (b.kind === 'primary') btn.classList.add('is-primary');
      else if (b.kind === 'danger') btn.classList.add('is-danger');
      btn.dataset.act = b.id;
      btn.textContent = b.label;
      btn.addEventListener('click', () => close(b.id));
      actionsEl.appendChild(btn);
    }

    const onKey = (e) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        close(null);
      }
    };
    window.addEventListener('keydown', onKey, true);
    root.querySelector('.modal-backdrop').addEventListener('click', () => close(null));

    document.body.appendChild(root);
    requestAnimationFrame(() => root.classList.add('is-open'));

    if (onMount) onMount(root.querySelector('.modal-panel'), close);
    const focusEl = root.querySelector('input, textarea, .modal-btn');
    if (focusEl) setTimeout(() => focusEl.focus(), 30);
  });
}
