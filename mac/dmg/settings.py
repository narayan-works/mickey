# dmgbuild layout. Paths come from make_dmg.sh.
app = defines["app"]
files = [app]
symlinks = {"Applications": "/Applications"}
background = defines["background"]
format = "UDZO"
window_rect = ((200, 160), (922, 546))  # background height plus the title bar
default_view = "icon-view"
icon_size = 145  # the artwork inside an icon is about 4/5 of this
text_size = 14
show_tab_view = False
show_toolbar = False
show_pathbar = False
show_status_bar = False
show_sidebar = False
icon_locations = {"Mickey.app": (197, 257), "Applications": (725, 256)}
# No hide_extensions: it adds Finder info to the app, which breaks its signature.
