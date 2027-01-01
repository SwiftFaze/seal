// The track list in a project's Edit window. Everything here stays in the window until Save sends it, so Cancel undoes it.
(function () {
  'use strict';

  var before = null;   // the list as the window opened

  function $(id) { return document.getElementById(id); }
  function list() { return document.querySelector('#members .members'); }
  function rows() { return Array.prototype.slice.call(list().children); }

  function refresh() {
    var all = rows();
    var ids = all.map(function (row) { return row.querySelector('[name="track"]').value; });
    all.forEach(function (row, i) {
      var name = row.querySelector('[name="title"]').value;
      var up = row.querySelector('[data-move="-1"]');
      var down = row.querySelector('[data-move="1"]');
      up.disabled = i === 0;
      down.disabled = i === all.length - 1;
      up.setAttribute('aria-label', 'Move ' + name + ' up');
      down.setAttribute('aria-label', 'Move ' + name + ' down');
      row.querySelector('[data-off]').setAttribute('aria-label', 'Take ' + name + ' off');
    });
    document.querySelectorAll('#members [data-value]').forEach(function (choice) {
      choice.dataset.taken = choice.dataset.value !== '' && ids.indexOf(choice.dataset.value) >= 0 ? 'yes' : '';
    });
    var most = Number($('members').dataset.most) || Infinity;
    document.querySelector('#members .adds').hidden = all.length >= most;
  }

  function add(id, name) {
    var row = $('new-member').content.firstElementChild.cloneNode(true);
    row.querySelector('[name="track"]').value = id;
    row.querySelector('[name="title"]').value = name;
    row.querySelector('[data-name]').textContent = name;
    list().appendChild(row);
    refresh();
    row.scrollIntoView({ block: 'nearest' });
  }

  document.addEventListener('seal:picked', function (event) { add(event.detail.id, event.detail.name); });

  document.addEventListener('click', function (event) {
    var button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.open === 'edit-project') {
      before = list().innerHTML;
      refresh();
    }
    var row = button.closest('.members li');
    if (!row) return;
    if (button.dataset.move) {
      var up = button.dataset.move === '-1';
      list().insertBefore(row, up ? row.previousElementSibling : row.nextElementSibling.nextElementSibling);
      refresh();
      if (!button.disabled) button.focus();
    } else if (button.dataset.off !== undefined) {
      row.remove();
      refresh();
    } else if (button.dataset.focus !== undefined) {
      var field = row.querySelector('[name="focused"]');
      var on = field.value !== 'true';
      field.value = String(on);
      button.textContent = on ? 'In focus' : 'Put in focus';
    }
  });

  // A dialog's close event doesn't bubble, but it can be caught on its way down.
  document.addEventListener('close', function (event) {
    if (event.target.id !== 'edit-project' || before === null) return;
    event.target.querySelector('form').reset();
    event.target.querySelector('.problem').hidden = true;
    list().innerHTML = before;
    before = null;
  }, true);

  // A name still in the field when Save is pressed was meant to be on the list. Capture phase, before htmx reads the form.
  document.addEventListener('submit', function (event) {
    var field = event.target.closest('#edit-project') && $('add-track');
    if (!field || !field.value.trim() || document.querySelector('#members .adds').hidden) return;
    var name = field.value.trim();
    field.value = '';
    var same = Array.prototype.filter.call(document.querySelectorAll('#track-choices [data-value]'), function (choice) {
      return choice.dataset.value && !choice.dataset.taken && choice.dataset.name.toLowerCase() === name.toLowerCase();
    });
    add(same.length === 1 ? same[0].dataset.value : '', same.length === 1 ? same[0].dataset.name : name);
  }, true);
})();
