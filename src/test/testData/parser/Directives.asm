        processor 6502
        org $2000, $ea
        seg.u vars
        dc.b "HELLO", 'A, 0
        .byte 1,2,3
        hex 1A2B 3C
        align $100
        echo "charsets: ", charsets
        include "..\macros.inc"
font    incbin "font.bin"
        incdir "inc"
render  subroutine
        subroutine
