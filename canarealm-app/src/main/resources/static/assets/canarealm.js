document.addEventListener("DOMContentLoaded", function () {
  var root = document.documentElement;
  var wide = window.matchMedia("(min-width: 992px)");
  var dark = window.matchMedia("(prefers-color-scheme: dark)");
  var sidebar = document.getElementById("sidebar");
  var sidebarToggles = document.querySelectorAll("[data-sidebar-toggle]");
  var themeToggles = document.querySelectorAll("[data-theme-toggle]");

  function saved(key) {
    try {
      return window.localStorage.getItem(key);
    } catch (ignored) {
      return null;
    }
  }

  function save(key, value) {
    try {
      window.localStorage.setItem(key, value);
    } catch (ignored) {
      return;
    }
  }

  function drawerOpen() {
    return !wide.matches && root.classList.contains("sb-open");
  }

  function syncSidebar() {
    var shown = wide.matches ? !root.classList.contains("sb-collapsed") : root.classList.contains("sb-open");
    sidebarToggles.forEach(function (button) {
      button.setAttribute("aria-expanded", shown ? "true" : "false");
    });
  }

  function focusFirstLink() {
    var first = sidebar.querySelector("a[href]");
    if (!first) {
      return;
    }
    first.focus();
    if (document.activeElement !== first) {
      window.requestAnimationFrame(function () {
        if (drawerOpen()) {
          first.focus();
        }
      });
    }
  }

  function closeDrawer(returnFocus) {
    root.classList.remove("sb-open");
    syncSidebar();
    if (returnFocus && sidebarToggles.length > 0) {
      sidebarToggles[0].focus();
    }
  }

  sidebarToggles.forEach(function (button) {
    button.addEventListener("click", function () {
      if (wide.matches) {
        save("canarealm.sidebar", root.classList.toggle("sb-collapsed") ? "collapsed" : "open");
      } else if (root.classList.toggle("sb-open") && sidebar) {
        focusFirstLink();
      }
      syncSidebar();
    });
  });
  document.querySelectorAll("[data-sidebar-close]").forEach(function (mask) {
    mask.addEventListener("click", function () {
      closeDrawer(true);
    });
  });
  document.addEventListener("keydown", function (event) {
    if (event.key === "Escape" && drawerOpen()) {
      closeDrawer(true);
    }
  });
  document.addEventListener("focusin", function (event) {
    var target = event.target;
    if (drawerOpen() && sidebar && !sidebar.contains(target) && !target.hasAttribute("data-sidebar-toggle")) {
      closeDrawer(false);
    }
  });
  wide.addEventListener("change", function () {
    root.classList.remove("sb-open");
    syncSidebar();
  });
  syncSidebar();

  function syncTheme() {
    var on = root.getAttribute("data-theme") === "dark";
    themeToggles.forEach(function (button) {
      button.setAttribute("aria-pressed", on ? "true" : "false");
    });
  }

  themeToggles.forEach(function (button) {
    button.addEventListener("click", function () {
      var next = root.getAttribute("data-theme") === "dark" ? "light" : "dark";
      root.setAttribute("data-theme", next);
      save("canarealm.theme", next);
      syncTheme();
    });
  });
  dark.addEventListener("change", function () {
    var choice = saved("canarealm.theme");
    if (choice !== "light" && choice !== "dark") {
      root.setAttribute("data-theme", dark.matches ? "dark" : "light");
      syncTheme();
    }
  });
  syncTheme();

  document.querySelectorAll("a[role=\"button\"]").forEach(function (link) {
    link.addEventListener("keydown", function (event) {
      if (event.key === " ") {
        event.preventDefault();
        link.click();
      }
    });
  });

  document.querySelectorAll("a[data-dialog]").forEach(function (link) {
    var dialog = document.getElementById(link.getAttribute("data-dialog"));
    if (!dialog || typeof dialog.showModal !== "function") {
      return;
    }
    link.addEventListener("click", function (event) {
      event.preventDefault();
      dialog.showModal();
      var field = dialog.querySelector("textarea, input:not([type=hidden])");
      if (field) {
        field.focus();
      }
    });
    dialog.querySelectorAll("[data-close]").forEach(function (button) {
      button.addEventListener("click", function () {
        dialog.close();
      });
    });
    dialog.addEventListener("close", function () {
      link.focus();
    });
  });

  document.querySelectorAll("[data-realm-switch]").forEach(function (menu) {
    var summary = menu.querySelector("summary");
    menu.addEventListener("keydown", function (event) {
      if (event.key === "Escape" && menu.open) {
        menu.open = false;
        if (summary) {
          summary.focus();
        }
      }
    });
    menu.addEventListener("focusout", function (event) {
      if (menu.open && event.relatedTarget && !menu.contains(event.relatedTarget)) {
        menu.open = false;
      }
    });
    document.addEventListener("click", function (event) {
      if (menu.open && !menu.contains(event.target)) {
        menu.open = false;
      }
    });
  });
});
