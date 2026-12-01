# GLSL Support (Velifaro)

A GLSL language plugin for CLion and other IntelliJ-based IDEs, forked from glsl4idea.

Current features:
* Syntax highlighting
* Grammar checking
* Support for all basic GLSL constructs, including structs and GLSL ES precision statements
* Basic support for preprocessor statements


Original code made by Yngve Devik Hammersland and Jean-Paul Balabanian.  
Changes made with permissions from original authors by Jan Polák (Darkyen).  

Licensed under GNU LGPL, see license file.

## Installation

1. Build the plugin ZIP with `./gradlew buildPlugin`.
2. Uninstall the previous **GLSL Support** plugin if it is installed. Both plugins register the same GLSL language and file types.
3. In **Settings → Plugins**, choose **Install Plugin from Disk** and select the `GLSL4Idea-Velifaro-*.zip` archive from `build/distributions`.
4. Restart the IDE.

## Development

### Testing
To test changes, there are some testing files in `testfiles` directory.
You can also test on [piglit](http://piglit.freedesktop.org), run `DownloadPiglit.sh` to download
and sort shaders for testing.
