import { GRID_MAX_WIDTH, gridColumns, gridItemMaxWidth } from '@/hooks/use-adaptive-layout';

// Window widths in points: iPhone 16 (393), iPad mini portrait (744),
// iPad Pro 11" portrait (834) and landscape (1194), iPad split-view thirds
// (~320/375), Stage Manager windows, and the two screens of a foldable.
describe('grid columns', () => {
    it('keep two deck columns on phones and narrow split-view panes', () => {
        expect(gridColumns(320, 190, 2)).toBe(2);
        expect(gridColumns(393, 190, 2)).toBe(2);
    });

    it('add columns as the window grows', () => {
        expect(gridColumns(744, 190, 2)).toBe(3);
        expect(gridColumns(834, 190, 2)).toBe(4);
        expect(gridColumns(1194, 190, 2)).toBe(5);
    });

    it('stop growing once the grid hits its max width', () => {
        expect(gridColumns(1366, 190, 2)).toBe(gridColumns(GRID_MAX_WIDTH, 190, 2));
        expect(gridColumns(2000, 190, 2, 5)).toBeLessThanOrEqual(5);
    });

    it('keep the PDF list single-column until two rows fit side by side', () => {
        expect(gridColumns(834, 420, 1, 2, 40)).toBe(1);
        expect(gridColumns(1194, 420, 1, 2, 40)).toBe(2);
    });

    it('give every item of a row the same width cap', () => {
        const cols = gridColumns(834, 190, 2);
        const w = gridItemMaxWidth(834, cols, 10);
        expect(w * cols + 20 * cols).toBeCloseTo(834 - 32);
    });
});
