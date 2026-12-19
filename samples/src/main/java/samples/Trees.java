package samples;

/** Binary trees: build a BST, invert it, and compute its depth recursively. */
public class Trees {
    static class TreeNode {
        int val;
        TreeNode left;
        TreeNode right;

        TreeNode(int val) {
            this.val = val;
        }
    }

    static TreeNode insert(TreeNode root, int val) {
        if (root == null) return new TreeNode(val);
        if (val < root.val) root.left = insert(root.left, val);
        else root.right = insert(root.right, val);
        return root;
    }

    static TreeNode invert(TreeNode node) {
        if (node == null) return null;
        TreeNode tmp = node.left;
        node.left = invert(node.right);
        node.right = invert(tmp);
        return node;
    }

    static int maxDepth(TreeNode node) {
        if (node == null) return 0;
        int left = maxDepth(node.left);
        int right = maxDepth(node.right);
        return 1 + Math.max(left, right);
    }

    public static void main(String[] args) {
        TreeNode root = null;
        for (int v : new int[]{8, 3, 10, 1, 6, 14, 4, 7, 13}) {
            root = insert(root, v);
        }
        int depth = maxDepth(root);
        root = invert(root);
        System.out.println(depth + " " + root.val);
    }
}
