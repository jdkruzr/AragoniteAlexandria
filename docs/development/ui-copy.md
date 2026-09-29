# UI copy

Use Title Case for screen and section titles, menu choices, and button text:
“PDF Password”, “Unlock PDF”, “Pen Settings”.

Use normal sentence case for instructions, explanations, status messages, empty
states, validation errors, and confirmation messages: “Enter the password to open
this PDF.” and “Ink saved in shared library”. Keep proper names and acronyms intact;
references to a named control retain that control’s spelling.

Author capitalization in Android string resources, not with runtime case conversion
or CSS. The reader’s packaged fallback dictionary is generated from
`app/notes/src/main/res/values/reader_chrome.xml`; native and web chrome should not
maintain separate copies. Never change capitalization in book text, notebook titles,
transcriptions, user input, identifiers, or protocol values.

Short choice menus remain compact. Dialogs with prose and text entry use the shared
`menuFormBody` / `menuFormActions` layout and `--menu-form-inset` / `--menu-form-gap`
tokens, so controls have breathing room without obscuring the popup border. Keep
actions reachable on narrow displays and when the keyboard reduces the viewport.
