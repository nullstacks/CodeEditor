# Icons

The icons inside Code Editor are drawn for this app. They live in the `Icons` object in `app/src/main/java/app/codeeditor/Theme.kt` and are drawn by `PathIcon`.

## Rules

- 24-unit grid, with shapes kept between 3 and 21 units.
- One 1.8-unit stroke with round caps and joins.
- An object with an inside, such as a folder or a page, gets a 16% tint of the same color. Arrows and symbols are lines only.
- Solid dots are used only for small details: the More dots and the keyboard keys.
- One color per icon, taken from the current theme.
- Every icon-only button needs a label, set with `describe()`.

## Sizes

| Where | Icon | Touch target |
| --- | --- | --- |
| Top bar and find bar | 22dp | 44dp wide or more |
| Menu | 22dp, tick 20dp | 48dp high |
| Tabs | 14dp close | 40dp wide or more |

The touch highlight of an icon button is always a true circle around the icon: 40dp, or 32dp for the tab close button. Use `discRipple()`.

## Shared parts

- New file uses the same page shape as the file badge, with the corner folded at the top right.
- Undo and Redo are mirror images.
- Go to line and Word wrap start from the same three text lines.

## App icon

The cloud with `</>` cut out of it is in `branding/logo.svg`. The launcher files in `res/drawable` use the same single path, so the colored and themed icons always match.
