# Look gallery

The looks in **Customise › Look › Look gallery** of the Core Builds Launcher. The launcher reads `gallery.json` from `main`.

- `looks/<id>.json`: one look each. Settings, a maker's name, and the name of a Core Builds wallpaper or Motion loop. No code, no web addresses and no other pictures.
- `previews/<id>.jpg`: a 1280x720 picture of Home wearing it, with only made-up shows on screen.
- `gallery.json`: made from those by `tools/build_look_gallery.py`. Don't edit it by hand.

## Taking in a look from the form

1. Save the attached file, then run `python tools/build_look_gallery.py --add core-look.json --id night-drive --name "Night Drive" --by someone`. It leaves out anything a look may not change.
2. Put it on a TV, check that everything can be read, and save the preview.
3. Run `python tools/build_look_gallery.py`.

When a look or its preview changes, raise its `rev` so TVs fetch the new picture. `needs` is the lowest launcher versionCode that can wear it.
