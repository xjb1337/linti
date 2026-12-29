/**
 * Minimal keyed DOM reconciler for zero-build LAN Web.
 *
 * Reuses existing element nodes when tag (and data-patch-key, if present)
 * match, then synchronizes attributes, form state, event listeners and
 * children in place. This keeps focus, text selection, scroll position and
 * input contents across high-frequency updates (filters, settings toggles,
 * option clicks, companion messages) without rebuilding the whole root.
 *
 * Strictly safe DOM APIs only: no innerHTML/outerHTML/insertAdjacentHTML/eval.
 */

function isTextNode(node) {
  return Boolean(node) && (node.nodeType === 3 || String(node.tagName || '').toUpperCase() === '#TEXT');
}

function isElementNode(node) {
  return Boolean(node) && !isTextNode(node) && Boolean(node.tagName);
}

function tagOf(node) {
  return String(node?.tagName || '').toUpperCase();
}

function childArray(node) {
  if (!node) return [];
  if (node.childNodes && typeof node.childNodes.length === 'number') {
    return Array.from(node.childNodes);
  }
  if (Array.isArray(node.children)) return node.children.slice();
  return [];
}

function patchKeyOf(node) {
  if (!isElementNode(node)) return null;
  if (typeof node.getAttribute === 'function') {
    const explicit = node.getAttribute('data-patch-key');
    if (explicit) return `k:${explicit}`;
    const id = node.getAttribute('id');
    if (id) return `i:${id}`;
  }
  if (node.dataset && node.dataset.patchKey) return `k:${node.dataset.patchKey}`;
  return null;
}

function listAttributes(node) {
  const out = new Map();
  if (!node) return out;
  const attrs = node.attributes;
  if (attrs) {
    if (typeof attrs.length === 'number' && typeof attrs.item === 'function') {
      for (let i = 0; i < attrs.length; i += 1) {
        const attr = attrs.item(i);
        if (attr && attr.name) out.set(attr.name, String(attr.value));
      }
    } else if (typeof attrs.length === 'number') {
      for (let i = 0; i < attrs.length; i += 1) {
        const attr = attrs[i];
        if (attr && attr.name) out.set(attr.name, String(attr.value));
      }
    } else if (typeof attrs === 'object') {
      for (const [key, value] of Object.entries(attrs)) {
        if (key === 'class' || key === 'id') continue;
        if (value !== null && value !== undefined) out.set(key, String(value));
      }
    }
  }
  if (typeof node.getAttribute === 'function' && typeof node.getAttributeNames === 'function') {
    for (const name of node.getAttributeNames()) {
      const value = node.getAttribute(name);
      if (value !== null && value !== undefined) out.set(name, String(value));
    }
  }
  return out;
}

function syncAttributes(existing, next) {
  const nextAttrs = listAttributes(next);
  const existingAttrs = listAttributes(existing);
  for (const [name, value] of nextAttrs.entries()) {
    if (name === 'class') continue;
    if (existingAttrs.get(name) !== value) {
      existing.setAttribute(name, value);
    }
  }
  for (const name of existingAttrs.keys()) {
    if (name === 'class' || nextAttrs.has(name)) continue;
    if (typeof existing.removeAttribute === 'function') {
      existing.removeAttribute(name);
    } else if (existing.attributes && !Array.isArray(existing.attributes)) {
      delete existing.attributes[name];
    }
  }
}

function syncListeners(existing, next) {
  const nextListeners = Array.isArray(next._lintiListeners) ? next._lintiListeners : [];
  const oldListeners = Array.isArray(existing._lintiListeners) ? existing._lintiListeners : [];
  if (nextListeners.length === 0 && oldListeners.length === 0) return;
  for (const [eventName, handler] of oldListeners) {
    if (typeof existing.removeEventListener === 'function') {
      existing.removeEventListener(eventName, handler);
    }
  }
  for (const [eventName, handler] of nextListeners) {
    if (typeof existing.addEventListener === 'function') {
      existing.addEventListener(eventName, handler);
    }
  }
  existing._lintiListeners = nextListeners.slice();
}

function syncProperties(existing, next) {
  if (typeof next.className === 'string' && existing.className !== next.className) {
    existing.className = next.className;
  }
  if (next._lintiValue !== undefined) {
    const nextValue = String(next._lintiValue);
    if (String(existing.value ?? '') !== nextValue) {
      existing.value = nextValue;
    }
  }
  if (next._lintiChecked !== undefined) {
    const nextChecked = Boolean(next._lintiChecked);
    if (Boolean(existing.checked) !== nextChecked) {
      existing.checked = nextChecked;
    }
  }
  for (const prop of ['disabled', 'selected', 'hidden', 'open']) {
    if (prop in next && Boolean(existing[prop]) !== Boolean(next[prop])) {
      existing[prop] = Boolean(next[prop]);
    }
  }
  if (next.dataset && typeof next.dataset === 'object' && existing.dataset) {
    for (const [key, value] of Object.entries(next.dataset)) {
      if (existing.dataset[key] !== String(value)) existing.dataset[key] = String(value);
    }
    for (const key of Object.keys(existing.dataset)) {
      if (!(key in next.dataset)) delete existing.dataset[key];
    }
  }
  if (next.style && typeof next.style === 'object' && existing.style) {
    for (const [key, value] of Object.entries(next.style)) {
      if (existing.style[key] !== value) existing.style[key] = value;
    }
  }
}

function sameNodeKind(existing, next) {
  if (!existing || !next) return false;
  if (isTextNode(existing) || isTextNode(next)) {
    return isTextNode(existing) && isTextNode(next);
  }
  if (tagOf(existing) !== tagOf(next)) return false;
  const existingKey = patchKeyOf(existing);
  const nextKey = patchKeyOf(next);
  if (nextKey || existingKey) return existingKey === nextKey;
  return true;
}

function insertAt(parent, node, index) {
  const current = childArray(parent);
  if (current[index] === node) return;
  const existingIndex = current.indexOf(node);
  if (typeof parent.insertBefore === 'function') {
    const reference = current[index] || null;
    if (reference && reference !== node) {
      parent.insertBefore(node, reference);
    } else if (existingIndex < 0) {
      parent.appendChild(node);
    }
    return;
  }
  if (existingIndex >= 0) {
    if (typeof parent.removeChild === 'function') parent.removeChild(node);
    else if (Array.isArray(parent.children)) parent.children.splice(existingIndex, 1);
  }
  parent.appendChild(node);
}

export function patchChildren(parent, nextChildren) {
  if (!parent) return;
  const nextList = nextChildren.filter((child) => child !== null && child !== undefined && child !== false);
  const existing = childArray(parent);
  const used = new Set();
  const keyMap = new Map();
  existing.forEach((child) => {
    const key = patchKeyOf(child);
    if (key && !keyMap.has(key)) keyMap.set(key, child);
  });

  const resolved = [];
  nextList.forEach((next, index) => {
    let candidate = null;
    const key = patchKeyOf(next);
    if (key && keyMap.has(key)) {
      const keyed = keyMap.get(key);
      if (!used.has(keyed) && sameNodeKind(keyed, next)) candidate = keyed;
    }
    if (!candidate) {
      const positional = existing[index];
      if (positional && !used.has(positional) && sameNodeKind(positional, next)) {
        candidate = positional;
      }
    }
    if (!candidate && !isTextNode(next) && patchKeyOf(next) === null) {
      const fallback = existing.find((item) => !used.has(item) && sameNodeKind(item, next));
      if (fallback) candidate = fallback;
    }
    if (candidate) {
      used.add(candidate);
      patchNode(candidate, next);
      resolved.push(candidate);
    } else {
      resolved.push(next);
    }
  });

  for (const child of existing) {
    if (!used.has(child)) {
      if (typeof parent.removeChild === 'function') {
        parent.removeChild(child);
      } else if (Array.isArray(parent.children)) {
        const idx = parent.children.indexOf(child);
        if (idx >= 0) parent.children.splice(idx, 1);
      }
    }
  }
  resolved.forEach((node, index) => {
    insertAt(parent, node, index);
  });
}

export function patchNode(existing, next) {
  if (!existing || !next) return next || existing;
  if (isTextNode(existing) && isTextNode(next)) {
    const nextText = String(next.textContent ?? '');
    if (String(existing.textContent ?? '') !== nextText) {
      existing.textContent = nextText;
    }
    return existing;
  }
  if (!sameNodeKind(existing, next)) return next;
  syncListeners(existing, next);
  syncAttributes(existing, next);
  syncProperties(existing, next);
  patchChildren(existing, childArray(next));
  return existing;
}

/**
 * Patch `nextContent` (a node or array of nodes) into a stable root element.
 * The root element identity is preserved so focus and scroll on root never reset.
 */
export function patchRoot(root, nextContent) {
  if (!root) return;
  const nextList = Array.isArray(nextContent) ? nextContent : [nextContent];
  patchChildren(root, nextList);
}
