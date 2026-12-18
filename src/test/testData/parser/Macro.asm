        mac add16c
        clc
        lda {1}
        adc #<{2}
        sta {1}
        if {2} > 255
          lda {1}+1
          adc #>{2}
          sta {1}+1
        else
          bcc .01
          inc {1}+1
.01
        endif
        endm

        add16c ptr, $28
        waitff1e
