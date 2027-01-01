// Choosing a track by typing. Every picker on a page shares one list, which moves to whichever is in use.
(function () {
  'use strict';

  var open = null;     // the picker whose list is showing
  var active = null;   // the choice Enter would take

  function list() { return document.getElementById('track-choices'); }
  function field(box) { return box.querySelector('[role="combobox"]'); }
  function chosen(box) { return box.querySelector('input[type="hidden"]'); }
  function choices() { return Array.prototype.slice.call(list().querySelectorAll('[role="option"]')); }

  function activate(choice) {
    if (active) active.setAttribute('aria-selected', 'false');
    active = choice || null;
    if (active) {
      active.setAttribute('aria-selected', 'true');
      active.scrollIntoView({ block: 'nearest' });
      field(open).setAttribute('aria-activedescendant', active.id);
    } else if (open) {
      field(open).removeAttribute('aria-activedescendant');
    }
  }

  function filter() {
    // With a track already chosen, opening the list again offers all of them.
    var text = chosen(open).value ? '' : field(open).value.trim();
    var words = text.toLowerCase().split(/\s+/).filter(Boolean);
    var shown = choices().filter(function (choice) {
      if (choice.dataset.new !== undefined) return offerNew(choice, text);
      var name = choice.dataset.words.toLowerCase();
      choice.hidden = !!choice.dataset.taken || !words.every(function (word) { return name.indexOf(word) >= 0; });
      return !choice.hidden;
    });
    list().querySelector('[data-none]').hidden = shown.length > 0;
    activate(words.length ? shown[0] : null);
  }

  /** The last choice, where a name that isn't there yet can be added. */
  function offerNew(choice, name) {
    var there = choices().some(function (other) { return (other.dataset.name || '').toLowerCase() === name.toLowerCase() && other !== choice; });
    choice.hidden = !name || there;
    choice.dataset.name = name;
    choice.firstElementChild.textContent = name;
    return !choice.hidden;
  }

  function show(box) {
    if (open === box || !list()) return;
    hide();
    open = box;
    box.appendChild(list());
    list().hidden = false;
    field(box).setAttribute('aria-expanded', 'true');
    var place = field(box).getBoundingClientRect();
    var below = window.innerHeight - place.bottom;
    list().classList.toggle('up', below < 340 && place.top > below);
    filter();
  }

  function hide() {
    if (!open) return;
    activate(null);
    field(open).setAttribute('aria-expanded', 'false');
    if (list()) list().hidden = true;
    open = null;
  }

  function set(box, id, name) {
    chosen(box).value = id;
    if (name !== undefined) field(box).value = name;
    if (box.dataset.adds === undefined) field(box).setCustomValidity(id || !field(box).value ? '' : 'Pick a track from the list.');
  }

  function take(choice) {
    // A picker that adds to a list passes its choice on and is ready for the next one.
    if (open.dataset.adds !== undefined) {
      var picked = { id: choice.dataset.value, name: choice.dataset.name };
      var box = open;
      field(box).value = '';
      hide();
      box.dispatchEvent(new CustomEvent('seal:picked', { bubbles: true, detail: picked }));
      return;
    }
    set(open, choice.dataset.value, choice.dataset.name);
    hide();
  }

  function pickerOf(event) { return event.target.closest ? event.target.closest('.picker') : null; }

  document.addEventListener('focusin', function (event) {
    if (event.target.matches('.picker [role="combobox"]')) show(pickerOf(event));
  });

  document.addEventListener('click', function (event) {
    if (event.target.matches('.picker [role="combobox"]')) show(pickerOf(event));
  });

  document.addEventListener('input', function (event) {
    if (!event.target.matches('.picker [role="combobox"]')) return;
    var box = pickerOf(event);
    set(box, '');
    if (open === box) filter(); else show(box);
  });

  // Pressing on the list must not take the focus from the field, or the list would close first.
  document.addEventListener('mousedown', function (event) {
    if (event.target.closest('#track-choices')) event.preventDefault();
  });
  document.addEventListener('click', function (event) {
    var choice = event.target.closest('#track-choices [role="option"]');
    if (choice && open) take(choice);
  });

  document.addEventListener('focusout', function (event) {
    if (!open || pickerOf(event) !== open) return;
    // A name typed in full counts as chosen, if only one track has it.
    if (!chosen(open).value && open.dataset.adds === undefined) {
      var name = field(open).value.trim().toLowerCase();
      var same = choices().filter(function (choice) { return choice.dataset.name.toLowerCase() === name; });
      if (same.length === 1) return take(same[0]);
    }
    hide();
  });

  document.addEventListener('keydown', function (event) {
    if (!event.target.matches('.picker [role="combobox"]')) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      if (!open) return show(pickerOf(event));
      var shown = choices().filter(function (choice) { return !choice.hidden; });
      var step = event.key === 'ArrowDown' ? 1 : -1;
      var at = active ? shown.indexOf(active) + step : step > 0 ? 0 : shown.length - 1;
      if (shown.length) activate(shown[(at + shown.length) % shown.length]);
    } else if (event.key === 'Enter' && open && active) {
      event.preventDefault();
      take(active);
    } else if (event.key === 'Escape' && open) {
      event.preventDefault();
      hide();
    }
  });

  // A saved form brings a new page, and a new list with it.
  document.addEventListener('htmx:afterSwap', function () { open = null; active = null; });
})();
