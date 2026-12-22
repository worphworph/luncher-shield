# Shield prototype

This experimental branch adds custom home rows to Luncher while keeping the automatic grid for apps without an explicit placement.

## Controls

Long-press OK on a tile. **Row and size** assigns it to an existing numbered row or creates the next row, changes width, height and row height, and moves an entire row up/down. Automatic layout removes the explicit placement. Move still reorders tiles within their row; use Row and size to transfer a tile into another row.

**Apps in tile** selects other installed TV apps (including hidden apps) for that tile. Press OK to choose one of the apps; a tile without additional available members launches directly. Additional apps may independently remain visible on the home screen; Hide can remove their standalone tiles without removing them from a group.

Custom rows scroll horizontally independently, without wrapping at their ends. Existing tile pictures and names remain usable. Empty rows are not separately created in this prototype.

## Acceptance

- Build the debug APK and run domain and preferences tests. 419 JVM domain tests passed using the project's Kotlin compiler and JUnit; the Android build and UI have not been verified yet.
- Install the debug application alongside the original app; do not replace the active launcher while testing.
- Test edits, moving whole rows, wide and square tiles, horizontal scrolling past the visible screen and its endpoints, group selection and app launching with the D-pad, Back, persistence after restart, and memory in idle and active states.
- Keep the prototype branch separate from main until the device test passes.
