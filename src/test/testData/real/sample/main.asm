; A small Plus/4 program, the sample the plugin's tests run on: prints a title and a frame counter, and changes
; the border color every 16 frames.
;
; Build: dasm main.asm -omain.prg -lmain.lst -smain.sym

        processor 6502

; ---- zero page
ptr          = $d0              ; text to print
dst          = ptr+2            ; where on the screen
counter      = dst+2            ; frames since start (16 bits)
ticks        = counter+2
color        = ticks+1
save_a       = color+1
save_x       = save_a+1
save_y       = save_x+1

; ---- TED and screen
SCREEN       = $0c00
COLORS       = $0800
SCREEN_WIDTH = 40
BACKGROUND   = $ff15
BORDER       = $ff19
RASTER       = $ff1d            ; current raster line, low 8 bits
FRAME_LINE   = 204              ; below the text area
WHITE        = $71
GREY         = $31
LINE_CHAR    = $40              ; horizontal line

TITLE_ROW    = 2
COUNTER_ROW  = 12
COUNTER_COL  = 18

        include "..\macros.inc"
        include "..\basic.inc"

        mac fill_row            ; {1}: first byte of a screen or color row, {2}: value
        ldx #SCREEN_WIDTH-1
        lda #{2}
.l01:   sta {1},x
        dex
        bpl .l01
        endm

start:
        lda #0
        sta counter
        sta counter+1
        sta ticks
        sta color
        sta BACKGROUND
        jsr clear_screen

        set16 ptr, title
        set16 dst, SCREEN+TITLE_ROW*SCREEN_WIDTH+10
        jsr print_string
        add16 dst, SCREEN_WIDTH*2
        set16 ptr, subtitle
        jsr print_string

        fill_row SCREEN+[TITLE_ROW+1]*SCREEN_WIDTH, LINE_CHAR
        fill_row COLORS+[TITLE_ROW+1]*SCREEN_WIDTH, GREY
        fill_row COLORS+COUNTER_ROW*SCREEN_WIDTH, WHITE

; once a frame: show the counter, count, change the border now and then
main_loop:
        jsr wait_frame
        jsr show_counter
        inc ticks
        add16 counter, 1
        jsr update_border
        jmp main_loop

clear_screen: subroutine
        ldx #0
.loop   lda #$20
        sta SCREEN,x
        sta SCREEN+$100,x
        sta SCREEN+$200,x
        sta SCREEN+$2e8,x
        lda #WHITE
        sta COLORS,x
        sta COLORS+$100,x
        sta COLORS+$200,x
        sta COLORS+$2e8,x
        inx
        bne .loop
        rts

; prints the zero-terminated text at ptr to dst
print_string: subroutine
        pushregs
        ldy #0
.loop   lda (ptr),y
        beq .done
        and #$3f                ; ASCII letters, digits and space to screen codes
        sta (dst),y
        iny
        bne .loop
.done
        popregs
        rts

; waits until the raster reaches FRAME_LINE, then until it has left it
wait_frame: subroutine
.wait   lda RASTER
        cmp #FRAME_LINE
        bne .wait
.leave  lda RASTER
        cmp #FRAME_LINE
        beq .leave
        rts

show_counter: subroutine
        pushregs
        ldx #0
        lda counter+1
        jsr put_hex
        lda counter
        jsr put_hex
        popregs
        rts

; A as two hex digits at column X of the counter, X += 2
put_hex: subroutine
        pha
        lsr
        lsr
        lsr
        lsr
        tay
        lda hex_digits,y
        sta SCREEN+COUNTER_ROW*SCREEN_WIDTH+COUNTER_COL,x
        inx
        pla
        and #$0f
        tay
        lda hex_digits,y
        sta SCREEN+COUNTER_ROW*SCREEN_WIDTH+COUNTER_COL,x
        inx
        rts

; every 16 frames the next border color
update_border: subroutine
        pushregs
        lda ticks
        and #$0f
        bne .done
        inc color
        lda color
        and #$07
        tay
        lda border_colors,y
        sta BORDER
.done
        popregs
        rts

        include "text.inc"

        align 256
font_data:
        incbin "font.bin"
font    = font_data

; work area
buffer:
        repeat 256
        dc.b 0
        repend
