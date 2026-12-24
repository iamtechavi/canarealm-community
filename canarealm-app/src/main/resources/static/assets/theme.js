(function () {
  var root = document.documentElement;
  var theme = null;
  root.classList.add("js");
  try {
    theme = window.localStorage.getItem("canarealm.theme");
    if (window.localStorage.getItem("canarealm.sidebar") === "collapsed") {
      root.classList.add("sb-collapsed");
    }
  } catch (ignored) {
    theme = null;
  }
  if (theme !== "light" && theme !== "dark") {
    theme = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light";
  }
  root.setAttribute("data-theme", theme);
}());
