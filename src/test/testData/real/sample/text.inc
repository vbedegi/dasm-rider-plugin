; Texts and tables. Texts are ASCII: print_string turns letters, digits and spaces into screen codes.

title:
        dc.b "DASM SAMPLE PROGRAM", 0
subtitle:
        dc.b "FRAMES SINCE START", 0

; screen codes of the hex digits
hex_digits:
        dc.b "0123456789", 1, 2, 3, 4, 5, 6

; border colors, luminance in the high nybble
border_colors:
        dc.b $71, $32, $55, $46, $67, $28, $5e, $3d
