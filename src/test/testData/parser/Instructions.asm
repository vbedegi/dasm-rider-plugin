        lda #<irqinit
        sta $fffe
        lda (ptr),y
        sta SCREEN+[xx*2],x
        jmp (vector)
        asl
        bne *-3
        lda.w $80
        bne .loop
